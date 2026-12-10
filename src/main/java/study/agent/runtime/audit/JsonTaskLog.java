package study.agent.runtime.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import org.springframework.ai.util.JsonHelper;

public final class JsonTaskLog<T> implements Consumer<T> {
    private final Path directory;
    private final Function<T, UUID> taskIdOf;
    private final String eventDescription;
    private final JsonHelper json = new JsonHelper();

    public JsonTaskLog(Path directory, Function<T, UUID> taskIdOf, String eventDescription) {
        this.directory = directory;
        this.taskIdOf = taskIdOf;
        this.eventDescription = eventDescription;
    }

    @Override
    public synchronized void accept(T event) {
        UUID taskId = taskIdOf.apply(event);
        try {
            Files.createDirectories(directory);
            Files.writeString(
                    directory.resolve(taskId + ".jsonl"),
                    json.toJson(event) + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException e) {
            System.err.println("Failed to write " + eventDescription + ", taskId=" + taskId + ", reason=" + e);
        }
    }
}
