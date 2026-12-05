package study.agent.runtime;

import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class ToolRegistry {
    private final Map<String, RegisteredTool> tools = new LinkedHashMap<>();

    public record RegisteredTool(ToolDefinition definition,
                                 ToolExecutor handler,
                                 ToolEffect effect
    ) {}

    enum ToolEffect {
        READ_ONLY,
        SIDE_EFFECT
    }

    void register(ToolDefinition definition, ToolExecutor handler, ToolEffect effect){
        RegisteredTool registeredTool = new RegisteredTool(definition, handler, effect);
        if (tools.containsKey(definition.name())){
            throw new IllegalArgumentException ("重复注册工具");
        }
        else {
            tools.put(definition.name(), registeredTool);
        }
    }

    Optional<RegisteredTool>  find(String name){
        return Optional.ofNullable(tools.get(name));
    }

    List<ToolDefinition> definitions(){
        return tools.values().stream().map(RegisteredTool::definition).toList();
    }
}
