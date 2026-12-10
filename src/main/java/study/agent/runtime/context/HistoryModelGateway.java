package study.agent.runtime.context;

import study.agent.runtime.AgentState;
import study.agent.runtime.ModelGateway;
import study.agent.runtime.ModelRequest;
import study.agent.runtime.ModelResponse;

import java.util.List;

public final class HistoryModelGateway implements ModelGateway {
    private final ModelGateway delegate;
    private final ConversationMemory memory;

    public HistoryModelGateway(ModelGateway delegate, List<AgentState> archivedTurns) {
        this.delegate = delegate;
        this.memory = new ConversationMemory(archivedTurns, ConversationMemory.DEFAULT_MAX_INPUT_BYTES);
    }

    @Override
    public ModelResponse generate(ModelRequest request) {
        var modelRequest = new ModelRequest(
                memory.selectMessages(request),
                request.toolSpecs(),
                request.systemPrompt()
        );
        return delegate.generate(modelRequest);
    }
}
