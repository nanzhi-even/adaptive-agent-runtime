package study.agent.runtime.session;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

public interface SessionStore {
    void save(SessionSnapshot snapshot) throws IOException;
    Optional<SessionSnapshot> load(UUID sessionId) throws IOException;
}
