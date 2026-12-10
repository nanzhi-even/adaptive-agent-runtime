package study.agent.runtime.tool;

import java.util.Objects;

public final class RegistryToolExecutor implements ToolExecutor {
    private static final String UNKNOWN_TOOL = "UNKNOWN_TOOL";

    private final ToolRegistry registry;

    public RegistryToolExecutor(ToolRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    @Override
    public ToolResult execute(ToolCall call) {
        var tool = registry.find(call.name());
        return tool.isPresent()
                ? tool.get().handler().execute(call)
                : new ToolResult.Failure(UNKNOWN_TOOL, call.name());
    }

    @Override
    public boolean hasSideEffect(ToolCall call) {
        return registry.find(call.name())
                .map(tool -> tool.effect() == ToolRegistry.ToolEffect.SIDE_EFFECT)
                .orElse(false);
    }
}
