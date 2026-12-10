package study.agent.runtime;

import java.time.Duration;

public record ModelResponse(AgentMessage.Assistant message,
                            ModelUsage usage,
                            Duration elapsed) {
}
