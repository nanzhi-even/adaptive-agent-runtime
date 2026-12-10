package study.agent.runtime.checkpoint;

import study.agent.runtime.AgentState;

import org.springframework.ai.util.JsonHelper;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;

public final class FileCheckpointerStore {
    private final Path directory;

    public FileCheckpointerStore(Path directory){
        this.directory = directory;
    }

    public void save(AgentState state) throws IOException{
        Files.createDirectories(directory);
       Path temp = Files.createTempFile(directory,"check-pointer",".temp");
       Path file =directory.resolve(state.taskId()+".json");
       String json = new JsonHelper().toJson(state);
       try {
           Files.writeString(temp,json);
           Files.move(temp,file, StandardCopyOption.ATOMIC_MOVE);
       }
       finally {
           Files.deleteIfExists(temp);
       }
    }

    public Optional<AgentState> load(UUID taskId) throws IOException{
        Path file =directory.resolve(taskId+".json");
        try{
            String json = Files.readString(file);
             AgentState state = new JsonHelper().fromJson(json, AgentState.class);
             if (state == null) {
                 throw new IOException("任务快照为空，任务 ID " + taskId);
             }
             return Optional.of(state);
        }catch (NoSuchFileException e) {
            return Optional.empty();
        }catch (IllegalStateException e) {
            throw new IOException("快照 JSON 无法解析，任务 ID " + taskId, e);
        }
    }

}
