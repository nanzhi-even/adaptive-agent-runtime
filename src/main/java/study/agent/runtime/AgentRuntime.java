package study.agent.runtime;

import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolExecutor;
import study.agent.runtime.tool.ToolResult;
import study.agent.runtime.tool.ToolSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static study.agent.runtime.AgentState.Status.READY_FOR_MODEL;

public final class AgentRuntime {
    private final ModelGateway model;
    private final ToolExecutor tools;
    private final List<ToolSpec> toolSpecs;
    private final Consumer<ModelCallEvent> onModelCall;

    @FunctionalInterface
    private interface CheckpointListener {
        void accept(List<AgentMessage> history, int modelCallsUsed, AgentState.Status status);
    }


    public AgentRuntime(ModelGateway model, ToolExecutor tools, List<ToolSpec> toolSpecs) {
        this(model, tools, toolSpecs, ignored -> {});
    }

    public AgentRuntime(ModelGateway model, ToolExecutor tools, List<ToolSpec> toolSpecs,
                        Consumer<ModelCallEvent> onModelCall) {
        this.model = model;
        this.tools = tools;
        this.toolSpecs = List.copyOf(toolSpecs);
        this.onModelCall = onModelCall;
    }


    public String run(String goal, int maxModelCalls) {
        List<AgentMessage> history = new ArrayList<>();
        history.add(new AgentMessage.User(goal));
        return runLoop(UUID.randomUUID(), history, 0, maxModelCalls,
                (messages, used, status) -> requireCheckpointForSideEffect(status));
    }

    public String resume(AgentState state) {
        return resume(state, checkpoint -> requireCheckpointForSideEffect(checkpoint.status()));
    }

    public static void requireCheckpointForSideEffect(AgentState.Status status) {
        if (status == AgentState.Status.SIDE_EFFECT_PENDING) {
            throw new IllegalStateException("副作用工具需要持久化快照");
        }
    }

    public String resume(AgentState state, Consumer<AgentState> onCheckpoint) {
        if (state.status() != READY_FOR_MODEL) {
            throw new IllegalStateException("Task is not ready for a model call: " + state.status());
        }
        return runLoop(state.taskId(), new ArrayList<>(state.history()),
                state.modelCallsUsed(), state.maxModelCalls(),
                (messages, used, status) -> {
                    AgentState checkpoint = new AgentState(
                            state.taskId(),
                            state.workspace(),
                            messages,
                            used,
                            state.maxModelCalls(),
                            status
                    );
                    // 2. 交给调用方（例如测试时的 checkpoints::add，或者后续的文件保存）
                    onCheckpoint.accept(checkpoint);
                }
                );
    }


    private String runLoop(UUID taskId, List<AgentMessage> history, int modelCallsUsed, int maxModelCalls,
                           CheckpointListener afterToolBatch) {
        if (maxModelCalls < 1) {
            throw new IllegalArgumentException("maxModelCalls must be positive");
        }
        if (modelCallsUsed < 0 || modelCallsUsed > maxModelCalls) {
            throw new IllegalArgumentException("modelCallsUsed must be between zero and maxModelCalls");
        }

        while (modelCallsUsed < maxModelCalls) {
            var request = new ModelRequest(List.copyOf(history), toolSpecs, "");
            ModelResponse response = model.generate(request);
            modelCallsUsed++;
            ModelUsage usage = response.usage();
            if (usage == null) {
                usage = new ModelUsage(null, null, null);
            }
            var elapsed = response.elapsed();
            onModelCall.accept(new ModelCallEvent(taskId, modelCallsUsed, usage.inputTokens(),
                    usage.outputTokens(), usage.cachedInputTokens(), elapsed == null ? null : elapsed.toMillis()));

            AgentMessage.Assistant reply = response.message();
            history.add(reply);
            if (reply.toolCalls().isEmpty()) {
                String text = reply.text();
                if (text == null || text.isBlank()) {
                    throw new IllegalStateException("Model returned an empty answer");
                }
                afterToolBatch.accept(List.copyOf(history), modelCallsUsed, AgentState.Status.COMPLETED);
                return text;
            }
            if (modelCallsUsed == maxModelCalls) {
                afterToolBatch.accept(List.copyOf(history), modelCallsUsed, AgentState.Status.BUDGET_EXHAUSTED);
                break;
            }
            // 本批包含副作用 → 先保存 SIDE_EFFECT_PENDING
            boolean hasSideEffect = reply.toolCalls().stream().anyMatch(tools::hasSideEffect);
            if (hasSideEffect) {
                afterToolBatch.accept(List.copyOf(history), modelCallsUsed, AgentState.Status.SIDE_EFFECT_PENDING);
            }
            for (ToolCall call : reply.toolCalls()) {
                String content = switch (tools.execute(call)) {
                    case ToolResult.Success success -> success.output();
                    case ToolResult.Failure failure -> failure.code() + ": " + failure.message();
                };
                history.add(new AgentMessage.Tool(call.id(), content));
            }
            afterToolBatch.accept(List.copyOf(history), modelCallsUsed, READY_FOR_MODEL);
        }
        throw new IllegalStateException("Model call budget exhausted: " + maxModelCalls);
    }
}
