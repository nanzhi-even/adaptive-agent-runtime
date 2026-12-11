package study.agent.runtime.tool.workspace;

import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolExecutor;
import study.agent.runtime.tool.ToolResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.stream.Collectors;

public class WorkspaceToolExecutor implements ToolExecutor {
    private static final String FILE_NOT_FOUND = "FILE_NOT_FOUND";
    private static final String FILE_TOO_LARGE = "FILE_TOO_LARGE";
    private static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
    private static final String ACCESS_DENIED = "ACCESS_DENIED";

    private final Path root;

    public Path getRoot(){
        return root;
    }

    public WorkspaceToolExecutor(Path workspace) throws IOException {
        this.root = workspace.toRealPath();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("工作区必须是目录");
        }
    }

    @Override
    public ToolResult execute(ToolCall call) {
        String path = call.arguments().get("path");

        try {
            return switch (call.name()) {
                case "read_file"  -> readFile(path);
                case "list_files" -> listFiles(resolveInsideWorkspace(path));
                case "write_file" -> writeFile(path, call.arguments().get("content"));
                default -> throw new IllegalArgumentException("未知工具 " + call.name());
            };
        } catch (NoSuchFileException e) {
            return new ToolResult.Failure(FILE_NOT_FOUND, "找不到工作区路径 " + path);
        } catch (SecurityException e) {
            return new ToolResult.Failure(ACCESS_DENIED, e.getMessage());
        } catch (IllegalArgumentException e) {
            return new ToolResult.Failure(INVALID_ARGUMENT, e.getMessage());
        } catch (IOException e) {
            return new ToolResult.Failure("IO_ERROR", "无法访问工作区路径 " + path);
        }
    }

    private ToolResult readFile(String relativePath) throws IOException {
        Path path = resolveInsideWorkspace(relativePath);
        if (!Files.isRegularFile(path)) {
            return new ToolResult.Failure(INVALID_ARGUMENT, "目标不是普通文件");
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

    private ToolResult writeFile(String relativePath, String content) throws IOException {
        if (content == null) {
            return new ToolResult.Failure(INVALID_ARGUMENT, "缺少 content 参数");
        }

        Path path = resolveInsideWorkspace(relativePath);
        if (!Files.isRegularFile(path)) {
            return new ToolResult.Failure(INVALID_ARGUMENT, "目标不是普通文件");
        }

        try {
            Files.writeString(path, content, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            throw new UncheckedIOException("无法确认文件写入结果", e);
        }
        return new ToolResult.Success("写入成功");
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
