package study.agent.runtime.app;

import study.agent.runtime.AgentMessage;
import study.agent.runtime.AgentState;
import study.agent.runtime.checkpoint.FileCheckpointerStore;
import study.agent.runtime.tool.mcp.LocalMcpClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class StandaloneTaskService {
    private final FileCheckpointerStore checkpoints;
    private final LocalRuntimeFactory runtimes;
    private final int maxModelCalls;

    public StandaloneTaskService(FileCheckpointerStore checkpoints, LocalRuntimeFactory runtimes, int maxModelCalls) {
        this.checkpoints = checkpoints;
        this.runtimes = runtimes;
        this.maxModelCalls = maxModelCalls;
    }

    public UUID create(Path workspace, String goal) throws IOException {
        UUID taskId = UUID.randomUUID();
        var state = new AgentState(taskId, workspace.toRealPath().toString(), List.of(new AgentMessage.User(goal)),
                0, maxModelCalls, AgentState.Status.READY_FOR_MODEL);
        checkpoints.save(state);
        return taskId;
    }

    public Optional<String> resume(UUID taskId, boolean allowWrite, boolean allowCommand, boolean allowMcp)
            throws IOException {
        var loaded = checkpoints.load(taskId);
        if (loaded.isEmpty()) {
            return Optional.empty();
        }
        AgentState state = loaded.get();
        String answer = switch (state.status()) {
            case COMPLETED -> completedAnswer(state);
            case BUDGET_EXHAUSTED -> "预算耗尽";
            case SIDE_EFFECT_PENDING -> "上一次工具操作的结果待确认，请先核对工作区";
            case FAILED -> "任务执行失败";
            case ABANDONED -> "任务已结束";
            case READY_FOR_MODEL -> execute(state, allowWrite, allowCommand, allowMcp);
        };
        return Optional.of(answer);
    }

    private String execute(AgentState state, boolean allowWrite, boolean allowCommand, boolean allowMcp)
            throws IOException {
        try (var mcp = LocalMcpClient.open(allowMcp)) {
            var runtime = runtimes.createForTask(Path.of(state.workspace()), state.taskId(),
                    allowWrite, allowCommand, allowMcp, mcp.clientOrNull());
            return runtime.resume(state, checkpoint -> {
                try {
                    checkpoints.save(checkpoint);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private String completedAnswer(AgentState state) {
        if (!state.history().isEmpty() && state.history().getLast() instanceof AgentMessage.Assistant reply
                && reply.text() != null) {
            return reply.text();
        }
        return "已完成快照缺少最终答案";
    }
}
