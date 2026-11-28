package study.agent.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

public class AgentCli {
    public static void main(String[] args) throws IOException {
        if (args.length != 2 || args[0].isBlank() || args[1].isBlank()) {
            System.err.println("用法: AgentCli <工作区目录> <任务文本>");
            return;
        }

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

        List<ToolCallback> callbacks = List.of(asCallback(readFile), asCallback(listFiles));

        Path workspace = Path.of(args[0]);
        String goal = args[1];
        Path checkpointDir = Path.of(
                System.getProperty("user.home"),
                ".adaptive-agent-runtime",
                "checkpoints"
        );
        FileCheckpointerStore store = new FileCheckpointerStore(checkpointDir);
        AgentState state;
        if ("resume".equals(args[0])) {
            UUID uuid = UUID.fromString(args[1]);
            Optional<AgentState> loaded = store.load(uuid);
            if (loaded.isEmpty()) {
                System.err.println("找不到任务: " + uuid);
                return;
            }
            state = loaded.get();
            if (state.status().equals(AgentState.Status.COMPLETED)) {
                if (!state.history().isEmpty() && state.history().getLast() instanceof AgentMessage.Assistant reply) {
                    System.out.println(reply.text());
                    return;
                } else {
                    System.out.println("已完成快照缺少最终答案");
                    return;
                }
            }
            else if (state.status().equals(AgentState.Status.BUDGET_EXHAUSTED)) {
                System.out.println("预算耗尽");
                return;
            }
        }  else {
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
        ToolExecutor tools = new WorkspaceToolExecutor(Path.of(state.workspace()));
        ModelGateway modelGateway = new SpringAiModelGateway(createChatModel(callbacks));
        AgentRuntime runtime = new AgentRuntime(modelGateway, tools);

        System.out.println(runtime.resume(state, (agentstate)->{
                    try {
                        store.save(agentstate);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            )
        );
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
