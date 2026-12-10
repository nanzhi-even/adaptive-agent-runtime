package study.agent.runtime.session;

import org.springframework.ai.util.JsonHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;

public class FileSessionStore implements SessionStore{
    private Path sessionsDirectory;

    public FileSessionStore(Path seesions){
        this.sessionsDirectory = seesions;
    }

    @Override
    public void save(SessionSnapshot snapshot) throws IOException{
        Files.createDirectories(sessionsDirectory);
        String json = new JsonHelper().toJson(snapshot);
        Path target = sessionsDirectory.resolve(snapshot.sessionId() + ".json");
        Path temp = Files.createTempFile(sessionsDirectory, "session-", ".tmp");
        try{
            Files.writeString(temp, json);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        }finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public Optional<SessionSnapshot> load(UUID sessionId) throws IOException{
        Path target = sessionsDirectory.resolve(sessionId + ".json");
        SessionSnapshot snapshot;
        try {
            snapshot = new JsonHelper().fromJson(Files.readString(target), SessionSnapshot.class);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IllegalStateException e) {
            throw new IOException("会话 JSON 无法解析，会话 ID " + sessionId, e);
        }
        if (snapshot == null || !sessionId.equals(snapshot.sessionId())) {
            throw new IOException("会话文件与请求的 ID 不匹配，会话 ID " + sessionId);
        }
        if (snapshot.schemaVersion() != SessionSnapshot.CURRENT_SCHEMA_VERSION) {
            throw new IOException("不支持的会话文件版本 " + snapshot.schemaVersion() + "，会话 ID " + sessionId);
        }
        return Optional.of(snapshot);
    }

}
