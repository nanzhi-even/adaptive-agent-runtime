package study.agent.runtime;

import java.util.List;

public sealed interface AgentMessage {
    record User(String text) implements AgentMessage {
    }

    record Assistant(String text, List<ToolCall> toolCalls) implements AgentMessage {
    }

    record Tool(String callId, String content) implements AgentMessage {
    }
}
