package study.agent.runtime;

import java.nio.file.Path;

@FunctionalInterface
public interface ToolExecutor {
    ToolResult execute(ToolCall call);
}
