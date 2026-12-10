package study.agent.runtime.tool.workspace;

import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolExecutor;
import study.agent.runtime.tool.ToolResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.stream.Collectors;

public class WorkspaceToolExecutor implements ToolExecutor {
    private static final String FILE_NOT_FOUND = "FILE_NOT_FOUND";
    private static final String FILE_TOO_LARGE = "FILE_TOO_LARGE";
    private static final String WRITE_NOT_ALLOWED = "WRITE_NOT_ALLOWED";
    private static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
    private static final String ACCESS_DENIED = "ACCESS_DENIED";
    private static final String IO_ERROR = "IO_ERROR";

    private final Path root;
    private final boolean allowWrite;

    public Path getRoot(){
        return root;
    }

    public WorkspaceToolExecutor(Path workspace) throws IOException {
        this.root = workspace.toRealPath();
        allowWrite = false;
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("工作区必须是目录");
        }
    }

    public WorkspaceToolExecutor(Path workspace, boolean allowWrite) throws IOException {
        this.root = workspace.toRealPath();
        this.allowWrite = allowWrite;
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("工作区必须是目录");
        }
    }

    @Override
    public ToolResult execute(ToolCall call) {
        String path = call.arguments().get("path");

        // write_file 由 writeFiles 自行返回 ToolResult
        if ("write_file".equals(call.name())) {
            return writeFiles(path, call.arguments().get("content"));
        }

        try {
            return switch (call.name()) {
                case "read_file"  -> readFile(path);
                case "list_files" -> listFiles(resolveInsideWorkspace(path));
                default -> throw new IllegalArgumentException("未知工具 " + call.name());
            };
        } catch (NoSuchFileException e) {
            return new ToolResult.Failure(FILE_NOT_FOUND, "找不到工作区路径 " + path);
        } catch (IOException e) {
            throw new UncheckedIOException("读取工作区文件失败", e);
        }
    }

    private ToolResult readFile(String relativePath) throws IOException {
        Path path;
        try {
            path = resolveInsideWorkspace(relativePath);
        } catch (IllegalArgumentException e) {
            return new ToolResult.Failure(INVALID_ARGUMENT, e.getMessage());
        } catch (SecurityException e) {
            return new ToolResult.Failure(ACCESS_DENIED, e.getMessage());
        }

        int maxBytes = 64 * 1024;

        byte[] bytes;
        try (var input = Files.newInputStream(path)) {
            bytes = input.readNBytes(maxBytes + 1);
        }

        if (bytes.length > maxBytes) {
            return new ToolResult.Failure(FILE_TOO_LARGE, "文件超过 64 KiB");
        }

        String text = StandardCharsets.UTF_8.newDecoder()
                .decode(ByteBuffer.wrap(bytes))
                .toString();

        if (text.lines().limit(1001).count() > 1000) {
            return new ToolResult.Failure(FILE_TOO_LARGE, "文件超过 1000 行");
        }

        return new ToolResult.Success(text);
    }

    private ToolResult listFiles(Path path) throws IOException {
        try (var entries = Files.list(path)) {
            return new ToolResult.Success(entries
                    .map(entry -> entry.getFileName().toString())
                    .sorted()
                    .collect(Collectors.joining("\n")));
        }
    }

    private ToolResult writeFiles(String relativePath,String content){
        // 1. 先检查权限
        if (!allowWrite) {
            return new ToolResult.Failure(WRITE_NOT_ALLOWED, "未授权写入");
        }
        // 2. 缺少 content → 失败（但 "" 允许写入）
        if (content == null) {
            return new ToolResult.Failure(INVALID_ARGUMENT, "缺少 content 参数");
        }
        // 3. 解析路径 & 写入
        try {
            Path path = resolveInsideWorkspace(relativePath);
            if (!Files.isRegularFile(path)) {
                return new ToolResult.Failure(INVALID_ARGUMENT, "目标不是普通文件");
            }
            Files.writeString(path, content);
            return new ToolResult.Success("写入成功");
        } catch (NoSuchFileException e) {
            return new ToolResult.Failure(FILE_NOT_FOUND, "找不到文件: " + relativePath);
        } catch (SecurityException e) {
            return new ToolResult.Failure(ACCESS_DENIED, e.getMessage());
        } catch (IOException e) {
            return new ToolResult.Failure(IO_ERROR, "写入失败: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            // 覆盖：path 为 null/空白 → IllegalArgumentException
            //       path 含非法字符(bad|name) → InvalidPathException (子类)
            return new ToolResult.Failure(INVALID_ARGUMENT, e.getMessage());
        }
    }

    private Path resolveInsideWorkspace(String input) throws IOException {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("路径不能为空");
        }

        Path relative = Path.of(input);
        if (relative.getRoot() != null) {
            throw new SecurityException("只接受工作目录的相对路径");
        }

        Path candidate = root.resolve(relative).normalize();
        if (!candidate.startsWith(root)) {
            throw new SecurityException("相对路径不在工作区");
        }

        Path realPath = candidate.toRealPath();
        if (!realPath.startsWith(root)) {
            throw new SecurityException("绝对路径不在工作区");
        }

        return realPath;
    }
}
