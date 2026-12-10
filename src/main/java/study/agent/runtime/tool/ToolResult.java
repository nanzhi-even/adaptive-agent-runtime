package study.agent.runtime.tool;

public sealed interface ToolResult {
    record Success(String output) implements ToolResult {
    }

    record Failure(String code, String message) implements ToolResult {
    }
}
