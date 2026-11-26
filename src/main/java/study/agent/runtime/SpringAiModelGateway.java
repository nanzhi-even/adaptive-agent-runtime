package study.agent.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.util.JsonHelper;

public final class SpringAiModelGateway implements ModelGateway{
    private final ChatModel chatModel;
    private final JsonHelper json = new JsonHelper();

    public SpringAiModelGateway(ChatModel chatModel) {
        this.chatModel = chatModel;
    }

    @Override
    public AgentMessage.Assistant generate(List<AgentMessage> history) {
        var prompt = new Prompt(toSpringMessages(history));
        var generation = chatModel.call(prompt).getResult();
        if (generation == null) {
            throw new IllegalStateException("模型没有返回回复");
        }

        var reply = generation.getOutput();
        var calls = reply.getToolCalls().stream()
                .map(call -> new ToolCall(call.id(), call.name(), readArguments(call.arguments())))
                .toList();
        return new AgentMessage.Assistant(reply.getText(), calls);
    }

    private List<Message> toSpringMessages(List<AgentMessage> history){
        List<Message> messages = new ArrayList<>();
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
                        var request = calls.stream()
                                .filter(call -> call.id().equals(result.callId()))
                                .findFirst()
                                .orElseThrow(() -> new IllegalStateException(
                                        "工具结果找不到对应的调用 " + result.callId()));
                        results.add(new ToolResponseMessage.ToolResponse(
                                result.callId(), request.name(), result.content()));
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
}
