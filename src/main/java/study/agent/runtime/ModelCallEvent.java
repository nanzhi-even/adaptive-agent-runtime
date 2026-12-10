package study.agent.runtime;

import java.util.UUID;

public record ModelCallEvent(
        UUID taskId,
        int callNumber,
        Integer inputTokens,
        Integer outputTokens,
        Integer cachedInputTokens,
        Long durationMs
) {
}
