package study.agent.runtime;

public sealed interface ToolResult {
    record Success(String output) implements ToolResult {
    }

    record Failure(ErrorCode code, String message) implements ToolResult {
    }

    enum ErrorCode {
        FILE_NOT_FOUND,
        WRITE_NOT_ALLOWED, INVALID_ARGUMENT, ACCESS_DENIED, IO_ERROR, UNKNOWN_TOOL,
        UNKNOWN_COMMAND,COMMAND_TIMEOUT,COMMAND_FAILED,MCP_TOOL_ERROR,MCP_CALL_FAILED,
        MCP_TIMEOUT
    }
}
