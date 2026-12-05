package study.agent.runtime;


@FunctionalInterface
public interface ToolExecutor {
    ToolResult execute(ToolCall call);
    default boolean hasSideEffect(ToolCall call){
        return false;
    }
}
