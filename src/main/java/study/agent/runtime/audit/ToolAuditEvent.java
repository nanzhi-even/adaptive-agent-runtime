package study.agent.runtime.audit;

import java.util.UUID;

public record ToolAuditEvent(
        UUID taskId,
        String callId,
        String toolName,
        long durationMs,
        boolean success,
        String errorCode
) {
}
