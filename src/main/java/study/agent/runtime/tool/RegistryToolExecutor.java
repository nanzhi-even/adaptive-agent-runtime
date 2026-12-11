package study.agent.runtime.tool;

import java.util.Objects;
import java.util.function.Predicate;

import static study.agent.runtime.tool.ToolRegistry.ToolEffect.READ_ONLY;
import static study.agent.runtime.tool.ToolRegistry.ToolEffect.SIDE_EFFECT;

public final class RegistryToolExecutor implements ToolExecutor {
    private static final String UNKNOWN_TOOL = "UNKNOWN_TOOL";

    private final ToolRegistry registry;
    private final Predicate<ToolCall> authorize;

    public RegistryToolExecutor(ToolRegistry registry) {
        this(registry, call -> false);
    }

    public RegistryToolExecutor(ToolRegistry registry, Predicate<ToolCall> authorize) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.authorize = Objects.requireNonNull(authorize, "authorize must not be null");
    }

    @Override
    public ToolResult execute(ToolCall call) {
        return execute(call, () -> {
            throw new IllegalStateException("副作用工具需要持久化快照");
        });
    }

    @Override
    public ToolResult execute(ToolCall call, Runnable beforeSideEffect) {
        var tool = registry.find(call.name()).orElse(null);
        if (tool == null) {
            return new ToolResult.Failure(UNKNOWN_TOOL, call.name());
        }
        if (tool.effect() != READ_ONLY && !authorize.test(call)) {
            return new ToolResult.Failure("AUTHORIZATION_DENIED", "本次工具调用未获用户授权");
        }
        if (tool.effect() == SIDE_EFFECT) {
            beforeSideEffect.run();
        }
        return tool.handler().execute(call);
    }
}
