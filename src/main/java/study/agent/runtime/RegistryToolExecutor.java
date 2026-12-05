package study.agent.runtime;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static study.agent.runtime.ToolResult.ErrorCode.UNKNOWN_TOOL;

public class RegistryToolExecutor implements ToolExecutor {
    private final ToolRegistry toolRegistry;
    private final UUID taskId;
    private final Consumer<ToolAuditEvent> auditConsumer;

    public RegistryToolExecutor(ToolRegistry registry) {
        this(registry, null, ignored -> {});
    }

    public RegistryToolExecutor(ToolRegistry registry, Consumer<ToolAuditEvent> auditConsumer) {
        this(registry, null, auditConsumer);
    }

    public RegistryToolExecutor(ToolRegistry registry, UUID taskId, Consumer<ToolAuditEvent> auditConsumer) {
        this.toolRegistry = Objects.requireNonNull(registry, "registry must not be null");
        this.taskId = taskId;
        this.auditConsumer = Objects.requireNonNull(auditConsumer, "auditConsumer must not be null");
    }

    @Override
    public ToolResult execute(ToolCall call) {
        long startNanos = System.nanoTime();
        Optional<ToolRegistry.RegisteredTool> tool = toolRegistry.find(call.name());
        ToolResult result = tool.isPresent()
                ? tool.get().handler().execute(call)
                : new ToolResult.Failure(UNKNOWN_TOOL, call.name());
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        auditConsumer.accept(toAuditEvent(call, result, durationMs));
        return result;
    }

    @Override
    public boolean hasSideEffect(ToolCall call) {
        return toolRegistry.find(call.name())
                .map(registeredTool -> registeredTool.effect() == ToolRegistry.ToolEffect.SIDE_EFFECT)
                .orElse(false);
    }

    private ToolAuditEvent toAuditEvent(ToolCall call, ToolResult result, long durationMs) {
        return switch (result) {
            case ToolResult.Success ignored ->
                    new ToolAuditEvent(taskId, call.id(), call.name(), durationMs, true, null);
            case ToolResult.Failure failure ->
                    new ToolAuditEvent(taskId, call.id(), call.name(), durationMs, false, failure.code());
        };
    }
}
