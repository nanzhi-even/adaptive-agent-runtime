package study.agent.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.stream.Collectors;

public class WorkspaceToolExecutor implements ToolExecutor {
    private final Path root;
    private boolean allowWrite;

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
            String output = switch (call.name()) {
                case "read_file"  -> Files.readString(resolveInsideWorkspace(path));
                case "list_files" -> listFiles(resolveInsideWorkspace(path));
                default -> throw new IllegalArgumentException("未知工具 " + call.name());
            };
            return new ToolResult.Success(output);
        } catch (NoSuchFileException e) {
            return new ToolResult.Failure(ToolResult.ErrorCode.FILE_NOT_FOUND, "找不到工作区路径 " + path);
        } catch (IOException e) {
            throw new UncheckedIOException("读取工作区文件失败", e);
        }
    }

    private String listFiles(Path path) throws IOException {
        try (var entries = Files.list(path)) {
            return entries
                    .map(entry -> entry.getFileName().toString())
                    .sorted()
                    .collect(Collectors.joining("\n"));
        }
    }

    private ToolResult writeFiles(String relativePath,String content){
        // 1. 先检查权限
        if (!allowWrite) {
            return new ToolResult.Failure(ToolResult.ErrorCode.WRITE_NOT_ALLOWED, "未授权写入");
        }
        // 2. 缺少 content → 失败（但 "" 允许写入）
        if (content == null) {
            return new ToolResult.Failure(ToolResult.ErrorCode.INVALID_ARGUMENT, "缺少 content 参数");
        }
        // 3. 解析路径 & 写入
        try {
            Path path = resolveInsideWorkspace(relativePath);
            if (!Files.isRegularFile(path)) {
                return new ToolResult.Failure(ToolResult.ErrorCode.INVALID_ARGUMENT, "目标不是普通文件");
            }
            Files.writeString(path, content);
            return new ToolResult.Success("写入成功");
        } catch (NoSuchFileException e) {
            return new ToolResult.Failure(ToolResult.ErrorCode.FILE_NOT_FOUND, "找不到文件: " + relativePath);
        } catch (SecurityException e) {
            return new ToolResult.Failure(ToolResult.ErrorCode.ACCESS_DENIED, e.getMessage());
        } catch (IOException e) {
            return new ToolResult.Failure(ToolResult.ErrorCode.IO_ERROR, "写入失败: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            // 覆盖：path 为 null/空白 → IllegalArgumentException
            //       path 含非法字符(bad|name) → InvalidPathException (子类)
            return new ToolResult.Failure(ToolResult.ErrorCode.INVALID_ARGUMENT, e.getMessage());}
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
