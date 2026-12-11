package study.agent.runtime.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ToolRegistry {
    private final Map<String, RegisteredTool> tools = new LinkedHashMap<>();

    public record RegisteredTool(ToolSpec definition, ToolExecutor handler, ToolEffect effect) {}

    public enum ToolEffect {
        READ_ONLY,
        APPROVAL_REQUIRED,
        SIDE_EFFECT
    }

    public void register(ToolSpec definition, ToolExecutor handler, ToolEffect effect) {
        var registeredTool = new RegisteredTool(definition, handler, effect);
        if (tools.putIfAbsent(definition.name(), registeredTool) != null) {
            throw new IllegalArgumentException("重复注册工具");
        }
    }

    public Optional<RegisteredTool> find(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    public List<ToolSpec> definitions() {
        return tools.values().stream().map(RegisteredTool::definition).toList();
    }
}
