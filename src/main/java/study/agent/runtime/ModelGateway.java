package study.agent.runtime;

import java.util.List;

@FunctionalInterface
public interface ModelGateway {
    AgentMessage.Assistant generate(List<AgentMessage> history);
}
