package study.agent.runtime;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.util.JsonHelper;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

public class AgentCli {
    record CliArgs(String target, String argument, boolean allowWrite, boolean allowCommand, boolean allowMcp) {
    }

    public static void main(String[] args) throws IOException {
        Optional<CliArgs> parsed = parseArgs(args);
        if (parsed.isEmpty()) {
            System.err.println("""
                    用法
                      AgentCli [--allow-write] [--allow-command] [--allow-mcp]  <工作区目录> <任务文本>
                      AgentCli [--allow-write] [--allow-command] [--allow-mcp] resume <任务ID>
                    """);
            return;
        }
        CliArgs cliArgs = parsed.get();

        Path checkpointDir = Path.of(
                System.getProperty("user.home"),
                ".adaptive-agent-runtime",
                "checkpoints"
        );
        FileCheckpointerStore store = new FileCheckpointerStore(checkpointDir);
        AgentState state;
        if ("resume".equals(cliArgs.target())) {
            UUID uuid = UUID.fromString(cliArgs.argument());
            Optional<AgentState> loaded = store.load(uuid);
            if (loaded.isEmpty()) {
                System.err.println("找不到任务: " + uuid);
                return;
            }
            state = loaded.get();
            if (state.status().equals(AgentState.Status.COMPLETED)) {
                if (!state.history().isEmpty() && state.history().getLast() instanceof AgentMessage.Assistant reply) {
                    System.out.println(reply.text());
                } else {
                    System.out.println("已完成快照缺少最终答案");
                }
                return;
            }
            else if (state.status().equals(AgentState.Status.BUDGET_EXHAUSTED)) {
                System.out.println("预算耗尽");
                return;
            }
            else if (state.status().equals(AgentState.Status.SIDE_EFFECT_PENDING)) {
                System.out.println("上一次工具操作的结果待确认，请先核对工作区");
                return;
            }
        } else {
            Path workspace = Path.of(cliArgs.target());
            String goal = cliArgs.argument();
            List<AgentMessage> history = new ArrayList<>();
            history.add(new AgentMessage.User(goal));
            state = new AgentState(
                    UUID.randomUUID(),
                    workspace.toRealPath().toString(),
                    history,
                    0,
                    8,
                    AgentState.Status.READY_FOR_MODEL
            );
            store.save(state);
            System.out.println(state.taskId());
        }
        JsonToolAuditSink jsonToolAuditSink = new JsonToolAuditSink(checkpointDir.resolveSibling("audit"));
        McpSyncClient mcpClient = null;
        try {
            if (cliArgs.allowMcp()) {
                mcpClient = LocalMcpClient.create();
                mcpClient.initialize();
            }
            ToolRegistry toolRegistry = createToolRegistry(
                    Path.of(state.workspace()), cliArgs.allowWrite(), cliArgs.allowCommand(), cliArgs.allowMcp, mcpClient);
            RegistryToolExecutor toolExecutor = new RegistryToolExecutor(toolRegistry,state.taskId(),jsonToolAuditSink);
            List<ToolCallback> callbacks = toolRegistry.definitions().stream().map(AgentCli::asCallback).toList();
            ModelGateway modelGateway = new SpringAiModelGateway(createChatModel(callbacks));
            AgentRuntime runtime = new AgentRuntime(modelGateway, toolExecutor);

            System.out.println(runtime.resume(state, (agentstate)->{
                        try {
                            store.save(agentstate);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                )
            );
        } finally {
            if (mcpClient != null && !mcpClient.closeGracefully()) {
                System.err.println("本地 MCP 客户端关闭待确认");
            }
        }
    }

    static Optional<CliArgs> parseArgs(String[] args) {
        if (args == null) {
            return Optional.empty();
        }
        boolean allowWrite = false;
        boolean allowCommand = false;
        boolean allowMcp = false;
        List<String> positional = new ArrayList<>();
        for (String arg : args) {
            if ("--allow-write".equals(arg)) {
                allowWrite = true;
            } else if ("--allow-command".equals(arg)) {
                allowCommand = true;
            } else if ("--allow-mcp".equals(arg)){
                allowMcp = true;
            }
            else if (arg != null && arg.startsWith("--")) {
                return Optional.empty();
            } else {
                positional.add(arg);
            }
        }
        if (positional.size() != 2
                || positional.get(0) == null || positional.get(0).isBlank()
                || positional.get(1) == null || positional.get(1).isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new CliArgs(positional.get(0), positional.get(1), allowWrite, allowCommand, allowMcp));
    }

    static ToolRegistry createToolRegistry(Path workspace, boolean allowWrite, boolean allowCommand, boolean allowMcp, McpSyncClient mcpClient)
            throws IOException {
        var tools = new WorkspaceToolExecutor(workspace, allowWrite);
        ToolDefinition readFile = ToolDefinition.builder()
                .name("read_file")
                .description("读取工作区内一个文件的内容")
                .inputSchema("""
                {
                  "type": "object",
                  "properties": {"path": {"type": "string"}},
                  "required": ["path"]
                }
                """)
                .build();
        ToolDefinition listFiles = ToolDefinition.builder()
                .name("list_files")
                .description("列出工作区内指定目录的直接子项。path 使用工作区相对路径，传 '.' 表示工作区根目录。")
                .inputSchema(readFile.inputSchema())
                .build();
        ToolDefinition writeFile = ToolDefinition.builder()
                .name("write_file")
                .description("覆盖写入工作区内已有普通文件的内容，content 允许为空字符串。")
                .inputSchema("""
                {
                  "type": "object",
                  "properties": {
                    "path": {"type": "string"},
                    "content": {"type": "string"}
                  },
                  "required": ["path", "content"]
                }
                """)
                .build();

        ToolRegistry toolRegistry = new ToolRegistry();
        toolRegistry.register(readFile, tools, ToolRegistry.ToolEffect.READ_ONLY);
        toolRegistry.register(listFiles, tools, ToolRegistry.ToolEffect.READ_ONLY);
        if (allowWrite) {
            toolRegistry.register(writeFile, tools, ToolRegistry.ToolEffect.SIDE_EFFECT);
        }
        if (allowCommand) {
            registerCommandTool(toolRegistry, tools.getRoot());
        }
        if (allowMcp && mcpClient != null) registerProjectRuleTool(toolRegistry, mcpClient);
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

        var definition = ToolDefinition.builder()
                .name("run_command")
                .description(description)
                .inputSchema("""
                    {
                      "type": "object",
                      "properties": {"commandId": {"type": "string"}},
                      "required": ["commandId"],
                      "additionalProperties": false
                    }
                    """)
                .build();

        registry.register(definition, new RunCommandTool(workspace, new CommandRunner(), commands),
                ToolRegistry.ToolEffect.SIDE_EFFECT);
    }

    private static void registerProjectRuleTool(ToolRegistry registry, McpSyncClient client) {
        var tool = client.listTools().tools().stream()
                .filter(candidate -> "get_project_rule".equals(candidate.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "本地 MCP 服务未提供 get_project_rule"));

        var definition = ToolDefinition.builder()
                .name(tool.name())
                .description(tool.description())
                .inputSchema(new JsonHelper().toJson(tool.inputSchema()))
                .build();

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

    private static ChatModel createChatModel(List<ToolCallback> callbacks) throws IOException {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        Properties config = yaml.getObject();
        if (config == null) {
            throw new IllegalStateException("无法加载 application.yaml");
        }

        String modelName = config.getProperty("agent.model.name", "").strip();
        String baseUrl = config.getProperty("agent.model.base-url", "").strip();
        if (modelName.isBlank() || baseUrl.isBlank()) {
            throw new IllegalStateException("请在 application.yaml 中填写 agent.model.name 和 agent.model.base-url");
        }

        DeepSeekApi api = DeepSeekApi.builder().baseUrl(baseUrl).apiKey(readApiKey()).build();
        DeepSeekChatOptions options = DeepSeekChatOptions.builder()
                .model(modelName)
                .disableThinking()
                .toolCallbacks(callbacks)
                .build();
        return DeepSeekChatModel.builder().deepSeekApi(api).options(options).build();
    }

    private static String readApiKey() throws IOException {
        Path configPath = Path.of("model.local.ini");
        if (!Files.isRegularFile(configPath)) {
            configPath = Path.of("..", "model.local.ini");
        }
        if (!Files.isRegularFile(configPath)) {
            throw new IOException("请从仓库根目录或 java-runtime 启动，并在仓库根目录保留 model.local.ini");
        }

        Properties local = new Properties();
        try (var reader = Files.newBufferedReader(configPath)) {
            local.load(reader);
        }
        String apiKey = local.getProperty("api_key", "").strip();
        if (apiKey.isBlank()) {
            throw new IllegalStateException("请在 model.local.ini 中填写 api_key");
        }
        return apiKey;
    }

    private static ToolCallback asCallback(ToolDefinition definition) {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String arguments) {
                throw new UnsupportedOperationException("工具由 AgentRuntime 调用");
            }
        };
    }
}
