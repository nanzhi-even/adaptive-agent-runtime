package study.agent.runtime.audit;

import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolExecutor;
import study.agent.runtime.tool.ToolResult;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class AuditedToolExecutor implements ToolExecutor {
    private static final String EXECUTION_ERROR = "TOOL_EXECUTION_ERROR";
    private static final System.Logger LOGGER = System.getLogger(AuditedToolExecutor.class.getName());

    private final ToolExecutor delegate;
    private final UUID taskId;
    private final Consumer<ToolAuditEvent> auditSink;

    public AuditedToolExecutor(ToolExecutor delegate, UUID taskId, Consumer<ToolAuditEvent> auditSink) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.taskId = taskId;
        this.auditSink = Objects.requireNonNull(auditSink, "auditSink must not be null");
    }

    @Override
    public ToolResult execute(ToolCall call) {
        return audit(call, () -> delegate.execute(call));
    }

    @Override
    public ToolResult execute(ToolCall call, Runnable beforeSideEffect) {
        return audit(call, () -> delegate.execute(call, beforeSideEffect));
    }

    private ToolResult audit(ToolCall call, Supplier<ToolResult> action) {
        long started = System.nanoTime();
        ToolResult result;
        try {
            result = action.get();
        } catch (RuntimeException failure) {
            record(call, started, false, EXECUTION_ERROR);
            throw failure;
        }
        switch (result) {
            case ToolResult.Success ignored -> record(call, started, true, null);
            case ToolResult.Failure failure -> record(call, started, false, failure.code());
        }
        return result;
    }

    private void record(ToolCall call, long started, boolean success, String errorCode) {
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        try {
            auditSink.accept(new ToolAuditEvent(taskId, call.id(), call.name(), durationMs, success, errorCode));
        } catch (RuntimeException failure) {
            LOGGER.log(System.Logger.Level.WARNING, "无法写入工具审计，任务 ID " + taskId);
        }
    }
}
