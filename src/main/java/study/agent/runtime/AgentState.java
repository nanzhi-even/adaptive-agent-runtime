package study.agent.runtime;


import java.io.IOException;
import java.util.List;
import java.util.UUID;

public record AgentState(
        UUID taskId,
        String workspace,
        List<AgentMessage> history,
        int modelCallsUsed,
        int maxModelCalls,
        Status status
) {
    public AgentState {
        history = List.copyOf(history);
    }

    public enum Status {
        READY_FOR_MODEL,
        COMPLETED,
        BUDGET_EXHAUSTED,
        SIDE_EFFECT_PENDING,
        FAILED,
        ABANDONED
    }
}
