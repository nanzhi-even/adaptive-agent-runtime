package study.agent.runtime;

import org.springframework.ai.util.JsonHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.Consumer;

public class JsonToolAuditSink implements Consumer<ToolAuditEvent>{
    private Path directory;

    public JsonToolAuditSink(Path file){
        directory=file;
    }

    @Override
    public void accept(ToolAuditEvent toolAuditEvent) {
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve(toolAuditEvent.taskId()+".jsonl");
            Files.writeString(
                    file,
                    new JsonHelper().toJson(toolAuditEvent) + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException e) {
            System.err.println(
                    "Failed to write tool audit event, taskId=" + toolAuditEvent.taskId()
                            + ", reason=" + e);
        }
    }
}
