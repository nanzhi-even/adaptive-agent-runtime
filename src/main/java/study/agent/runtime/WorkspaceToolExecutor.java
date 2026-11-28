package study.agent.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.stream.Collectors;

public class WorkspaceToolExecutor implements ToolExecutor {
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
            String output = switch (call.name()) {
                case "read_file" -> Files.readString(resolveInsideWorkspace(path));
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
