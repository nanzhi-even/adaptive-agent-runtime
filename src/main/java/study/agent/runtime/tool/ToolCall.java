package study.agent.runtime.tool;

import java.util.Map;

public record ToolCall(String id, String name, Map<String, String> arguments) {
}
