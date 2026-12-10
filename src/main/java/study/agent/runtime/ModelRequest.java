package study.agent.runtime;

import study.agent.runtime.tool.ToolSpec;

import java.util.List;

public record ModelRequest(List<AgentMessage> messages,
                           List<ToolSpec> toolSpecs,
                           String systemPrompt) {
}
