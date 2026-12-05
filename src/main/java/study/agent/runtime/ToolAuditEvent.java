package study.agent.runtime;

import java.util.UUID;

public record ToolAuditEvent(
        UUID taskId,
        String callId,
        String toolName,
        long durationMs,
        boolean success,
        ToolResult.ErrorCode errorCode
) {
}
