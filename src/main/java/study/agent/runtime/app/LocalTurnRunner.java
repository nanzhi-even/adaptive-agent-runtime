package study.agent.runtime.app;

import study.agent.runtime.AgentRuntime;
import study.agent.runtime.AgentState;
import study.agent.runtime.ModelCallEvent;
import study.agent.runtime.ModelGateway;
import study.agent.runtime.audit.AuditedToolExecutor;
import study.agent.runtime.audit.JsonTaskLog;
import study.agent.runtime.audit.JsonToolAuditSink;
import study.agent.runtime.context.HistoryModelGateway;
import study.agent.runtime.tool.RegistryToolExecutor;
import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolRegistryFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

public final class LocalTurnRunner implements SessionService.TurnRunner {
    private final ModelGateway baseModel;
    private final BiPredicate<Path, ToolCall> authorize;
    private final JsonToolAuditSink toolAudit;
    private final JsonTaskLog<ModelCallEvent> modelUsage;

    public LocalTurnRunner(Path dataDirectory, ModelGateway baseModel, BiPredicate<Path, ToolCall> authorize) {
        this.baseModel = baseModel;
        this.authorize = authorize;
        toolAudit = new JsonToolAuditSink(dataDirectory.resolve("audit"));
        modelUsage = new JsonTaskLog<>(dataDirectory.resolve("model-usage"),
                ModelCallEvent::taskId, "model call event");
    }

    @Override
    public void run(AgentState state, List<AgentState> archivedTurns, Consumer<AgentState> onCheckpoint)
            throws IOException {
        Path workspace = Path.of(state.workspace()).toRealPath();
        var registry = ToolRegistryFactory.create(workspace);
        var model = new HistoryModelGateway(baseModel, archivedTurns);
        var tools = new AuditedToolExecutor(new RegistryToolExecutor(registry,
                call -> authorize.test(workspace, call)), state.taskId(), toolAudit);
        new AgentRuntime(model, tools, registry.definitions(), modelUsage).resume(state, onCheckpoint);
    }
}
