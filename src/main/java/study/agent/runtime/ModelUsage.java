package study.agent.runtime;

public record ModelUsage(Integer inputTokens,
                         Integer outputTokens,
                         Integer cachedInputTokens) {
}
