package study.agent.runtime.app;

import study.agent.runtime.AgentMessage;
import study.agent.runtime.AgentRuntime;
import study.agent.runtime.AgentState;
import study.agent.runtime.checkpoint.FileCheckpointerStore;
import study.agent.runtime.session.SessionSnapshot;
import study.agent.runtime.session.SessionStore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

public final class SessionService {
    private static final Map<UUID, ReentrantLock> SESSION_LOCKS = new ConcurrentHashMap<>();
    private final RuntimeFactory runtimeFactory;
    private final int maxModelCalls;
    private final SessionStore store;
    private final Path sessionsDirectory;
    private final FileCheckpointerStore checkpointerStore;

    public SessionService(RuntimeFactory runtimeFactory, int maxModelCalls, SessionStore store,
                          Path sessionsDirectory, FileCheckpointerStore checkpointerStore) {
        this.runtimeFactory = runtimeFactory;
        this.maxModelCalls = maxModelCalls;
        this.store = store;
        this.sessionsDirectory = sessionsDirectory;
        this.checkpointerStore = checkpointerStore;
    }

    public StartResult start(Path workspace, String input) throws IOException {
        requireInput(input);
        UUID sessionId = createSession(workspace);
        String answer = send(sessionId, input);
        return new StartResult(sessionId, answer);
    }

    public String send(UUID sessionId, String input) throws IOException {
        requireInput(input);
        return withSessionLock(sessionId, () -> sendLocked(sessionId, input));
    }

    public Optional<String> recoverCompletedTurn(UUID sessionId) throws IOException {
        return withSessionLock(sessionId, () -> recoverCompletedTurnLocked(sessionId));
    }

    private <T> T withSessionLock(UUID sessionId, LockedOperation<T> operation) throws IOException {
        ReentrantLock jvmLock = sessionLock(sessionId);
        if (!jvmLock.tryLock()) {
            throw new IllegalStateException("会话正在执行");
        }

        try {
            Files.createDirectories(sessionsDirectory);
            Path path = sessionsDirectory.resolve(sessionId + ".lock");

            try (FileChannel channel = FileChannel.open(path, CREATE, WRITE);
                 FileLock fileLock = tryAcquireFileLock(channel)) {
                return operation.run();
            }
        } finally {
            jvmLock.unlock();
        }
    }

    List<AgentState> completedTurns(UUID sessionId) throws IOException {
        return requireSession(sessionId).turns();
    }

    private static ReentrantLock sessionLock(UUID sessionId) {
        if (sessionId == null) {
            throw new SessionNotFoundException();
        }
        return SESSION_LOCKS.computeIfAbsent(sessionId, id -> new ReentrantLock());
    }

    private String sendLocked(UUID sessionId, String input) throws IOException {
        var session = requireSession(sessionId);
        if (session.activeTurnId() != null) {
            throw new IllegalStateException("该会话有未完成的轮次");
        }
        return beginTurn(session, input);
    }

    private Optional<String> recoverCompletedTurnLocked(UUID sessionId) throws IOException {
        var session = requireSession(sessionId);
        UUID taskId = session.activeTurnId();
        if (taskId == null) {
            return Optional.empty();
        }

        var checkpoint = checkpointerStore.load(taskId)
                .orElseThrow(() -> new IOException("找不到活动轮快照，任务 ID " + taskId));
        if (!taskId.equals(checkpoint.taskId()) || session.workspace() == null
                || !session.workspace().equals(checkpoint.workspace())) {
            throw new IOException("活动轮快照与会话不匹配，任务 ID " + taskId);
        }
        if (checkpoint.status() == AgentState.Status.BUDGET_EXHAUSTED) {
            archiveCompletedTurn(session, checkpoint);
            return Optional.of("本轮预算耗尽");
        }
        if (checkpoint.status() == AgentState.Status.FAILED) {
            archiveCompletedTurn(session, checkpoint);
            return Optional.of("本轮执行失败");
        }
        if (checkpoint.status() == AgentState.Status.READY_FOR_MODEL) {
            TurnResult result = executeTurn(session, checkpoint);
            archiveCompletedTurn(session, result.completedTurn());
            return Optional.of(result.answer());
        }
        if (checkpoint.status() == AgentState.Status.SIDE_EFFECT_PENDING) {
            throw new IllegalStateException("上一次工具操作的结果待确认，请先人工核对工作区");
        }
        if (checkpoint.status() != AgentState.Status.COMPLETED) {
            throw new IllegalStateException("该会话有未完成的轮次");
        }
        if (checkpoint.history().isEmpty()
                || !(checkpoint.history().getLast() instanceof AgentMessage.Assistant answer)
                || answer.text() == null || answer.text().isBlank()
                || answer.toolCalls() == null || !answer.toolCalls().isEmpty()) {
            throw new IOException("活动轮快照缺少有效的最终答案，任务 ID " + taskId);
        }
        archiveCompletedTurn(session, checkpoint);
        return Optional.of(answer.text());
    }

    private static FileLock tryAcquireFileLock(FileChannel channel) throws IOException {
        FileLock lock;
        try {
            lock = channel.tryLock();
        } catch (OverlappingFileLockException e) {
            throw new IllegalStateException("会话正在执行", e);
        }
        if (lock == null) {
            throw new IllegalStateException("会话正在执行");
        }
        return lock;
    }

    public UUID createSession(Path workspace) throws IOException {
        Path root = workspace.toRealPath();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("工作区必须是目录");
        }
        UUID sessionId = UUID.randomUUID();
        var session = new SessionSnapshot(
                SessionSnapshot.CURRENT_SCHEMA_VERSION,
                sessionId,
                null,
                root.toString(),
                List.of()
        );
        store.save(session);
        return sessionId;
    }

    private SessionSnapshot requireSession(UUID sessionId) throws IOException {
        if (sessionId == null) {
            throw new SessionNotFoundException();
        }
        return store.load(sessionId).orElseThrow(SessionNotFoundException::new);
    }

    private static void requireInput(String input) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("输入不能为空");
        }
    }

    private String beginTurn(SessionSnapshot snapshot, String input) throws IOException {
        var initialState = new AgentState(
                UUID.randomUUID(),
                snapshot.workspace(),
                List.of(new AgentMessage.User(input)),
                0,
                maxModelCalls,
                AgentState.Status.READY_FOR_MODEL
        );

        checkpointerStore.save(initialState);
        store.save(new SessionSnapshot(snapshot.schemaVersion(), snapshot.sessionId(), initialState.taskId(),
                snapshot.workspace(), snapshot.turns()));


        TurnResult result = executeTurn(snapshot, initialState);
        archiveCompletedTurn(snapshot, result.completedTurn());
        return result.answer();
    }

    public void abandonPendingTurn(UUID sessionId, UUID expectedTaskId) throws IOException{
        var checkpointer = checkpointerStore.load(expectedTaskId);
        var session = store.load(sessionId);
        if (checkpointer.isEmpty() || session.isEmpty()) return;
        var pointer = checkpointer.get();
        var snapshot = session.get();

        if (snapshot.activeTurnId() != expectedTaskId)  return;

        if (pointer.status() == AgentState.Status.SIDE_EFFECT_PENDING){
            AgentState state = new AgentState(
                    pointer.taskId(),
                    pointer.workspace(),
                    pointer.history(),
                    pointer.modelCallsUsed(),
                    pointer.maxModelCalls(),
                    AgentState.Status.ABANDONED
            );
            archiveCompletedTurn(snapshot, state);
        }
        archiveCompletedTurn(snapshot, pointer);
    }

    private void archiveCompletedTurn(SessionSnapshot session, AgentState completedTurn) throws IOException {
        var completedTurns = new ArrayList<>(session.turns());
        if (completedTurns.stream().noneMatch(turn -> completedTurn.taskId().equals(turn.taskId()))) {
            completedTurns.add(completedTurn);
        }
        store.save(new SessionSnapshot(session.schemaVersion(), session.sessionId(), null,
                session.workspace(), completedTurns));
    }

    private TurnResult executeTurn(SessionSnapshot session, AgentState initialState) throws IOException {
        List<AgentState> checkpoints = new ArrayList<>();
        try {
            AgentRuntime runtime = runtimeFactory.create(
                    Path.of(initialState.workspace()), initialState.taskId(), session.turns());
            String answer = runtime.resume(initialState, checkpoint -> {
                AgentRuntime.requireCheckpointForSideEffect(checkpoint.status());
                try {
                    checkpointerStore.save(checkpoint);
                } catch (IOException e) {
                    throw new CheckpointWriteException(e);
                }
                checkpoints.add(checkpoint);
            });
            // resume 返回答案前会先交出 COMPLETED 快照。
            return new TurnResult(answer, checkpoints.getLast());
        } catch (CheckpointWriteException e) {
            throw e.getCause();
        } catch (RuntimeException failure) {
            AgentState lastSaved = checkpoints.isEmpty() ? initialState : checkpoints.getLast();
            if (lastSaved.status() == AgentState.Status.BUDGET_EXHAUSTED) {
                return new TurnResult("本轮预算耗尽", lastSaved);
            }
            if (Thread.currentThread().isInterrupted() || lastSaved.status() != AgentState.Status.READY_FOR_MODEL) {
                throw failure;
            }

            var failed = new AgentState(lastSaved.taskId(),
                    lastSaved.workspace(),
                    lastSaved.history(),
                    lastSaved.modelCallsUsed(),
                    lastSaved.maxModelCalls(),
                    AgentState.Status.FAILED);
            try {
                checkpointerStore.save(failed);
                archiveCompletedTurn(session, failed);
            } catch (IOException saveFailure) {
                saveFailure.addSuppressed(failure);
                throw saveFailure;
            }
            throw failure;
        }
    }

    public record StartResult(UUID sessionId, String answer) {}

    private record TurnResult(String answer, AgentState completedTurn) {}

    public static final class SessionNotFoundException extends IllegalArgumentException {
        private SessionNotFoundException() {
            super("找不到该会话");
        }
    }

    private static final class CheckpointWriteException extends UncheckedIOException {
        private CheckpointWriteException(IOException cause) {
            super(cause);
        }
    }

    @FunctionalInterface
    private interface LockedOperation<T> {
        T run() throws IOException;
    }

    @FunctionalInterface
    public interface RuntimeFactory {
        AgentRuntime create(Path workspace, UUID taskId, List<AgentState> archivedTurns) throws IOException;
    }
}
