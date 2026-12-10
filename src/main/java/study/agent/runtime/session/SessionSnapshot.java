package study.agent.runtime.session;

import study.agent.runtime.AgentState;

import java.util.List;
import java.util.UUID;

public record SessionSnapshot(
        int schemaVersion,
        UUID sessionId,
        UUID activeTurnId,
        String workspace,
        List<AgentState> turns
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public SessionSnapshot {
        turns = List.copyOf(turns);
    }
}
