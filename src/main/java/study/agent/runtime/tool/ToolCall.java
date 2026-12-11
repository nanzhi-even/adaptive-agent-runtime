package study.agent.runtime.tool;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record ToolCall(String id, String name, Map<String, String> arguments) {
    public ToolCall {
        arguments = Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
    }
}
