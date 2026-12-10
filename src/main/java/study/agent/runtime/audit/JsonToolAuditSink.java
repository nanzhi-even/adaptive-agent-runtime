package study.agent.runtime.audit;

import java.nio.file.Path;
import java.util.function.Consumer;

public class JsonToolAuditSink implements Consumer<ToolAuditEvent> {
    private final JsonTaskLog<ToolAuditEvent> log;

    public JsonToolAuditSink(Path directory) {
        log = new JsonTaskLog<>(directory, ToolAuditEvent::taskId, "tool audit event");
    }

    @Override
    public void accept(ToolAuditEvent toolAuditEvent) {
        log.accept(toolAuditEvent);
    }
}
