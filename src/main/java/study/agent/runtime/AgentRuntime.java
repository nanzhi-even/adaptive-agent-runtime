package study.agent.runtime;

import java.util.ArrayList;
import java.util.List;

public final class AgentRuntime {
    private final ModelGateway model;
    private final ToolExecutor tools;

    public AgentRuntime(ModelGateway model, ToolExecutor tools) {
        this.model = model;
        this.tools = tools;
    }

    public String run(String goal, int maxModelCalls) {
        if (maxModelCalls < 1) {
            throw new IllegalArgumentException("maxModelCalls must be positive");
        }
        List<AgentMessage> history = new ArrayList<>();
        history.add(new AgentMessage.User(goal));

        for (int turn = 1; turn <= maxModelCalls; turn++) {
            AgentMessage.Assistant reply = model.generate(List.copyOf(history));
            history.add(reply);
            if (reply.toolCalls().isEmpty()) {
                String text = reply.text();
                if (text == null || text.isBlank()) {
                    throw new IllegalStateException("Model returned an empty answer");
                }
                return text;
            }
            if (turn == maxModelCalls) {
                break;
            }
            for (ToolCall call : reply.toolCalls()) {
                String content = switch (tools.execute(call)) {
                    case ToolResult.Success success -> success.output();
                    case ToolResult.Failure failure -> failure.code().name() + ": " + failure.message();
                };
                history.add(new AgentMessage.Tool(call.id(), content));
            }
        }
        throw new IllegalStateException("Model call budget exhausted: " + maxModelCalls);
    }
}
