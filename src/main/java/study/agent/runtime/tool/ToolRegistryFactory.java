package study.agent.runtime.tool;

import study.agent.runtime.tool.command.CommandRunner;
import study.agent.runtime.tool.command.RunCommandTool;
import study.agent.runtime.tool.mcp.McpToolExecutor;
import study.agent.runtime.tool.workspace.WorkspaceToolExecutor;

import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.util.JsonHelper;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public final class ToolRegistryFactory {
    private ToolRegistryFactory() {}

    public static ToolRegistry create(Path workspace, boolean allowWrite, boolean allowCommand,
                                      boolean allowMcp, McpSyncClient mcpClient) throws IOException {
        var tools = new WorkspaceToolExecutor(workspace, allowWrite);
        var readFile = new ToolSpec("read_file", "读取工作区内一个文件的内容", """
                {
                  "type": "object",
                  "properties": {"path": {"type": "string"}},
                  "required": ["path"]
                }
                """);
        var listFiles = new ToolSpec("list_files", "列出工作区内指定目录的直接子项。path 使用工作区相对路径，传 '.' 表示工作区根目录。", readFile.inputSchema());
        var writeFile = new ToolSpec("write_file", "覆盖写入工作区内已有普通文件的内容，content 允许为空字符串。", """
                {
                  "type": "object",
                  "properties": {
                    "path": {"type": "string"},
                    "content": {"type": "string"}
                  },
                  "required": ["path", "content"]
                }
                """);

        ToolRegistry toolRegistry = new ToolRegistry();
        toolRegistry.register(readFile, tools, ToolRegistry.ToolEffect.READ_ONLY);
        toolRegistry.register(listFiles, tools, ToolRegistry.ToolEffect.READ_ONLY);
        if (allowWrite) {
            toolRegistry.register(writeFile, tools, ToolRegistry.ToolEffect.SIDE_EFFECT);
        }
        if (allowCommand) {
            registerCommandTool(toolRegistry, tools.getRoot());
        }
        if (allowMcp && mcpClient != null) {
            registerProjectRuleTool(toolRegistry, mcpClient);
        }
        return toolRegistry;
    }

    private static void registerCommandTool(ToolRegistry registry, Path workspace) {
        boolean windows = File.separatorChar == '\\';
        Path javaExe = Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java");
        Map<String, RunCommandTool.CommandSpec> commands = new LinkedHashMap<>();
        commands.put("java_version", new RunCommandTool.CommandSpec(
                List.of(javaExe.toString(), "-version"), Duration.ofSeconds(5)));

        String description = "执行已配置的命令。java_version 用于查看 Java 版本。";
        Optional<Path> maven = findMavenLauncher(windows);
        if (maven.isPresent()) {
            commands.put("maven_test", new RunCommandTool.CommandSpec(
                    List.of(maven.get().toString(), "-B", "-ntp", "-Dstyle.color=never", "test"),
                    Duration.ofMinutes(2)));
            description += "maven_test 用于运行任务工作区的 Maven 测试。";
        }

        var definition = new ToolSpec("run_command", description, """
                    {
                      "type": "object",
                      "properties": {"commandId": {"type": "string"}},
                      "required": ["commandId"],
                      "additionalProperties": false
                    }
                    """);

        registry.register(definition, new RunCommandTool(workspace, new CommandRunner(), commands),
                ToolRegistry.ToolEffect.SIDE_EFFECT);
    }

    private static void registerProjectRuleTool(ToolRegistry registry, McpSyncClient client) {
        var tool = client.listTools().tools().stream()
                .filter(candidate -> "get_project_rule".equals(candidate.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "本地 MCP 服务未提供 get_project_rule"));

        var definition = new ToolSpec(tool.name(), tool.description(), new JsonHelper().toJson(tool.inputSchema()));

        registry.register(
                definition,
                new McpToolExecutor(client, tool.name()),
                ToolRegistry.ToolEffect.READ_ONLY
        );
    }

    private static Optional<Path> findMavenLauncher(boolean windows) {
        String path = System.getenv("PATH");
        if (path == null) {
            return Optional.empty();
        }

        String launcher = windows ? "mvn.cmd" : "mvn";
        for (String entry : path.split(Pattern.quote(File.pathSeparator))) {
            String directory = entry.strip();
            if (windows && directory.length() >= 2 && directory.startsWith("\"") && directory.endsWith("\"")) {
                directory = directory.substring(1, directory.length() - 1);
            }
            try {
                Path candidate = Path.of(directory).resolve(launcher);
                if (candidate.isAbsolute() && Files.isRegularFile(candidate)
                        && (windows || Files.isExecutable(candidate))) {
                    return Optional.of(candidate);
                }
            } catch (InvalidPathException ignored) {
                // PATH can contain malformed entries. Continue to the next candidate.
            }
        }
        return Optional.empty();
    }
}
