package study.agent.runtime.model;

import study.agent.runtime.AgentMessage;
import study.agent.runtime.ModelGateway;
import study.agent.runtime.ModelRequest;
import study.agent.runtime.ModelResponse;
import study.agent.runtime.ModelUsage;
import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolSpec;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.util.JsonHelper;

public final class SpringAiModelGateway implements ModelGateway{
    private final ChatModel chatModel;
    private final DeepSeekChatOptions baseOptions;
    private final JsonHelper json = new JsonHelper();

    public SpringAiModelGateway(ChatModel chatModel, DeepSeekChatOptions baseOptions) {
        this.chatModel = chatModel;
        this.baseOptions = baseOptions;
    }

    @Override
    public ModelResponse generate(ModelRequest request) {
        List<ToolCallback> callbacks = request.toolSpecs().stream()
                .map(SpringAiModelGateway::asCallback)
                .toList();
        var options = baseOptions.mutate()
                .toolCallbacks(callbacks)
                .build();
        var prompt = new Prompt(toSpringMessages(request), options);

        long startedAt = System.nanoTime();
        var response = chatModel.call(prompt);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        var usage = response.getMetadata().getUsage();
        Integer cachedInputTokens = null;
        if ( usage.getNativeUsage() instanceof DeepSeekApi.Usage nativeUsage){
            var details = nativeUsage.promptTokensDetails();
            if (details!=null) cachedInputTokens=details.cachedTokens();
        }
        ModelUsage modelUsage = new ModelUsage(usage.getPromptTokens(), usage.getCompletionTokens(), cachedInputTokens);

        var generation = response.getResult();
        if (generation == null) {
            throw new IllegalStateException("模型没有返回回复");
        }
        var reply = generation.getOutput();
        var calls = reply.getToolCalls().stream()
                .map(call -> new ToolCall(call.id(), call.name(), readArguments(call.arguments())))
                .toList();
        AgentMessage.Assistant agentMessage = new AgentMessage.Assistant(reply.getText(), calls);

        return new ModelResponse(agentMessage, modelUsage, elapsed);
    }

    private List<Message> toSpringMessages(ModelRequest request) {
        List<Message> messages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            messages.add(new SystemMessage(request.systemPrompt()));
        }
        List<AgentMessage> history = request.messages();
        for (int i = 0; i < history.size(); i++) {
            switch (history.get(i)) {
                case AgentMessage.User user -> messages.add(new UserMessage(user.text()));
                case AgentMessage.Assistant assistant -> {
                    var calls = assistant.toolCalls().stream()
                            .map(call -> new AssistantMessage.ToolCall(
                                    call.id(), "function", call.name(), json.toJson(call.arguments())))
                            .toList();
                    messages.add(AssistantMessage.builder()
                            .content(assistant.text())
                            .toolCalls(calls)
                            .build());

                    List<ToolResponseMessage.ToolResponse> results = new ArrayList<>();
                    while (i + 1 < history.size()
                            && history.get(i + 1) instanceof AgentMessage.Tool result) {
                        var toolCall = calls.stream()
                                .filter(call -> call.id().equals(result.callId()))
                                .findFirst()
                                .orElseThrow(() -> new IllegalStateException(
                                        "工具结果找不到对应的调用 " + result.callId()));
                        results.add(new ToolResponseMessage.ToolResponse(
                                result.callId(), toolCall.name(), result.content()));
                        i++;
                    }
                    if (!results.isEmpty()) {
                        messages.add(ToolResponseMessage.builder().responses(results).build());
                    }
                }
                case AgentMessage.Tool result -> throw new IllegalStateException(
                        "工具结果前缺少助手消息 " + result.callId());
            }
        }
        return messages;
    }

    private Map<String, String> readArguments(String arguments){
        Map<String, String> result = new HashMap<>();
        json.fromJsonToMap(arguments).forEach((name, value) -> {
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException("工具参数必须是字符串 " + name);
            }
            result.put(name, text);
        });
        return Map.copyOf(result);
    }

    private static ToolCallback asCallback(ToolSpec spec) {
        var definition = ToolDefinition.builder()
                .name(spec.name())
                .description(spec.description())
                .inputSchema(spec.inputSchema())
                .build();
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
