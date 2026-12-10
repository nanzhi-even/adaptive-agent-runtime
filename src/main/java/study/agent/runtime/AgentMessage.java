package study.agent.runtime;

import study.agent.runtime.tool.ToolCall;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = AgentMessage.Tool.class, name = "tool"),
        @JsonSubTypes.Type(value = AgentMessage.User.class, name = "user"),
        @JsonSubTypes.Type(value = AgentMessage.Assistant.class, name = "assistant")
})
public sealed interface AgentMessage {
    record User(String text) implements AgentMessage {
    }

    record Assistant(String text, List<ToolCall> toolCalls) implements AgentMessage {
    }

    record Tool(String callId, String content) implements AgentMessage {
    }
}
