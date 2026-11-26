package study.agent.runtime;

public sealed interface ToolResult {
    record Success(String output) implements ToolResult {
    }

    record Failure(ErrorCode code, String message) implements ToolResult {
    }

    enum ErrorCode {
        FILE_NOT_FOUND
    }
}
