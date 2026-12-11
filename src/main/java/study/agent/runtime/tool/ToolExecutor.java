package study.agent.runtime.tool;

@FunctionalInterface
public interface ToolExecutor {
    ToolResult execute(ToolCall call);

    // A side-effecting dispatcher must call this hook before starting an authorized effect.
    default ToolResult execute(ToolCall call, Runnable beforeSideEffect) {
        return execute(call);
    }
}
