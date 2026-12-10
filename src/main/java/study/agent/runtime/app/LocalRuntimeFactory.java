package study.agent.runtime.app;

import study.agent.runtime.AgentRuntime;
import study.agent.runtime.AgentState;
import study.agent.runtime.ModelCallEvent;
import study.agent.runtime.ModelGateway;
import study.agent.runtime.audit.AuditedToolExecutor;
import study.agent.runtime.audit.JsonTaskLog;
import study.agent.runtime.audit.JsonToolAuditSink;
import study.agent.runtime.context.HistoryModelGateway;
import study.agent.runtime.model.DeepSeekModelFactory;
import study.agent.runtime.tool.RegistryToolExecutor;
import study.agent.runtime.tool.ToolRegistry;
import study.agent.runtime.tool.ToolRegistryFactory;

import io.modelcontextprotocol.client.McpSyncClient;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

public final class LocalRuntimeFactory {
    private final ModelGateway baseModel;
    private final JsonToolAuditSink toolAudit;
    private final JsonTaskLog<ModelCallEvent> modelUsage;

    public LocalRuntimeFactory(Path dataDirectory) {
        baseModel = DeepSeekModelFactory.lazy();
        toolAudit = new JsonToolAuditSink(dataDirectory.resolve("audit"));
        modelUsage = new JsonTaskLog<>(dataDirectory.resolve("model-usage"),
                ModelCallEvent::taskId, "model call event");
    }

    public AgentRuntime createForSession(Path workspace, UUID taskId, List<AgentState> archivedTurns)
            throws IOException {
        var registry = ToolRegistryFactory.create(workspace, false, false, false, null);
        var model = new HistoryModelGateway(baseModel, archivedTurns);
        return assemble(model, registry, taskId);
    }

    AgentRuntime createForTask(Path workspace, UUID taskId, boolean allowWrite, boolean allowCommand,
                               boolean allowMcp, McpSyncClient client) throws IOException {
        var registry = ToolRegistryFactory.create(workspace, allowWrite, allowCommand, allowMcp, client);
        return assemble(baseModel, registry, taskId);
    }

    private AgentRuntime assemble(ModelGateway model, ToolRegistry registry, UUID taskId) {
        var executor = new AuditedToolExecutor(new RegistryToolExecutor(registry), taskId, toolAudit);
        return new AgentRuntime(model, executor, registry.definitions(), modelUsage);
    }
}
