package study.agent.runtime.tool;


@FunctionalInterface
public interface ToolExecutor {
    ToolResult execute(ToolCall call);
    default boolean hasSideEffect(ToolCall call){
        return false;
    }
}
