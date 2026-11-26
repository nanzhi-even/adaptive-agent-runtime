package study.agent.runtime;

import java.util.Map;

public record ToolCall(String id, String name, Map<String, String> arguments) {
}
