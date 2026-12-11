package study.agent.runtime.app;

import study.agent.runtime.AgentMessage;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

public final class SessionService {
    private static final Map<UUID, ReentrantLock> SESSION_LOCKS = new ConcurrentHashMap<>();
    private final TurnRunner turnRunner;
    private final int maxModelCalls;
    private final SessionStore store;
    private final Path sessionsDirectory;
    private final FileCheckpointerStore checkpointerStore;

    public SessionService(TurnRunner turnRunner, int maxModelCalls, SessionStore store,
                          Path sessionsDirectory, FileCheckpointerStore checkpointerStore) {
        this.turnRunner = turnRunner;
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

    public Optional<String> recoverActiveTurn(UUID sessionId) throws IOException {
        return withSessionLock(sessionId, () -> recoverActiveTurnLocked(sessionId));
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

    private Optional<String> recoverActiveTurnLocked(UUID sessionId) throws IOException {
        var session = requireSession(sessionId);
        UUID taskId = session.activeTurnId();
        if (taskId == null) {
            return Optional.empty();
        }

        var checkpoint = loadCheckpoint(session, taskId);
        if (checkpoint.status() == AgentState.Status.READY_FOR_MODEL) {
            return Optional.of(executeAndArchive(session, checkpoint));
        }
        if (checkpoint.status() == AgentState.Status.SIDE_EFFECT_PENDING) {
            throw new IllegalStateException("上一次工具操作的结果待确认，请先人工核对工作区。任务 ID " + taskId);
        }
        return Optional.of(archiveAndAnswer(session, checkpoint));
    }

    private AgentState loadCheckpoint(SessionSnapshot session, UUID taskId) throws IOException {
        var checkpoint = checkpointerStore.load(taskId)
                .orElseThrow(() -> new IOException("找不到活动轮快照，任务 ID " + taskId));
        if (!taskId.equals(checkpoint.taskId()) || session.workspace() == null
                || !session.workspace().equals(checkpoint.workspace())) {
            throw new IOException("活动轮快照与会话不匹配，任务 ID " + taskId);
        }
        return checkpoint;
    }

    private String archiveAndAnswer(SessionSnapshot session, AgentState terminal) throws IOException {
        String answer = switch (terminal.status()) {
            case COMPLETED -> completedAnswer(terminal);
            case BUDGET_EXHAUSTED -> "本轮预算耗尽";
            case FAILED -> "本轮执行失败";
            case ABANDONED -> "本轮已结束";
            default -> throw new IllegalStateException("只能归档已结束的轮次");
        };
        archiveTurn(session, terminal);
        return answer;
    }

    private String completedAnswer(AgentState checkpoint) throws IOException {
        if (checkpoint.history().isEmpty()
                || !(checkpoint.history().getLast() instanceof AgentMessage.Assistant answer)
                || answer.text() == null || answer.text().isBlank()
                || answer.toolCalls() == null || !answer.toolCalls().isEmpty()) {
            throw new IOException("活动轮快照缺少有效的最终答案，任务 ID " + checkpoint.taskId());
        }
        return answer.text();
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
        var active = new SessionSnapshot(snapshot.schemaVersion(), snapshot.sessionId(), initialState.taskId(),
                snapshot.workspace(), snapshot.turns());
        store.save(active);
        return executeAndArchive(active, initialState);
    }

    public void abandonPendingTurn(UUID sessionId, UUID expectedTaskId) throws IOException {
        withSessionLock(sessionId, () -> {
            var session = requireSession(sessionId);
            if (expectedTaskId == null || !expectedTaskId.equals(session.activeTurnId())) {
                throw new IllegalArgumentException("任务 ID 与当前活动轮不匹配");
            }
            var checkpoint = loadCheckpoint(session, expectedTaskId);
            if (checkpoint.status() != AgentState.Status.SIDE_EFFECT_PENDING) {
                throw new IllegalStateException("当前活动轮未处于待核对状态");
            }
            archiveTurn(session, withStatus(checkpoint, AgentState.Status.ABANDONED));
            return null;
        });
    }

    private void archiveTurn(SessionSnapshot session, AgentState terminal) throws IOException {
        if (!terminal.taskId().equals(session.activeTurnId())) {
            throw new IllegalStateException("归档任务与当前活动轮不匹配");
        }
        var archivedTurns = new ArrayList<>(session.turns());
        if (archivedTurns.stream().noneMatch(turn -> terminal.taskId().equals(turn.taskId()))) {
            archivedTurns.add(terminal);
        }
        store.save(new SessionSnapshot(session.schemaVersion(), session.sessionId(), null,
                session.workspace(), archivedTurns));
    }

    private String executeAndArchive(SessionSnapshot session, AgentState initialState) throws IOException {
        var lastSaved = new AtomicReference<>(initialState);
        try {
            turnRunner.run(initialState, session.turns(), checkpoint -> {
                try {
                    checkpointerStore.save(checkpoint);
                } catch (IOException e) {
                    throw new CheckpointWriteException(e);
                }
                lastSaved.set(checkpoint);
            });
        } catch (CheckpointWriteException e) {
            throw e.getCause();
        } catch (IOException | RuntimeException failure) {
            AgentState checkpoint = lastSaved.get();
            if (checkpoint.status() != AgentState.Status.BUDGET_EXHAUSTED) {
                if (!Thread.currentThread().isInterrupted()
                        && checkpoint.status() == AgentState.Status.READY_FOR_MODEL) {
                    recordFailure(session, checkpoint, failure);
                }
                throw failure;
            }
        }
        return archiveAndAnswer(session, lastSaved.get());
    }

    private void recordFailure(SessionSnapshot session, AgentState checkpoint, Exception failure) throws IOException {
        var failed = withStatus(checkpoint, AgentState.Status.FAILED);
        try {
            checkpointerStore.save(failed);
            archiveTurn(session, failed);
        } catch (IOException saveFailure) {
            saveFailure.addSuppressed(failure);
            throw saveFailure;
        }
    }

    private static AgentState withStatus(AgentState state, AgentState.Status status) {
        return new AgentState(state.taskId(), state.workspace(), state.history(),
                state.modelCallsUsed(), state.maxModelCalls(), status);
    }

    public record StartResult(UUID sessionId, String answer) {}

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
    public interface TurnRunner {
        void run(AgentState state, List<AgentState> archivedTurns, Consumer<AgentState> onCheckpoint)
                throws IOException;
    }
}
