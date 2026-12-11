package study.agent.runtime.tool;

import study.agent.runtime.tool.command.RunCommandTool;
import study.agent.runtime.tool.mcp.LocalMcpClient;
import study.agent.runtime.tool.mcp.McpToolExecutor;
import study.agent.runtime.tool.mcp.ProjectRuleMcpServer;
import study.agent.runtime.tool.workspace.WorkspaceToolExecutor;

import java.io.IOException;
import java.nio.file.Path;

public final class ToolRegistryFactory {
    private ToolRegistryFactory() {}

    public static ToolRegistry create(Path workspace) throws IOException {
        var tools = new WorkspaceToolExecutor(workspace);
        var readFile = new ToolSpec("read_file", "读取工作区内一个文件的内容", """
                {
                  "type": "object",
                  "properties": {"path": {"type": "string"}},
                  "required": ["path"]
                }
                """);
        var listFiles = new ToolSpec("list_files", "列出工作区内指定目录的直接子项。path 使用工作区相对路径，传 '.' 表示工作区根目录。", readFile.inputSchema());
        var writeFile = new ToolSpec("write_file", "用户授权后覆盖写入工作区内已有普通文件。content 可以为空字符串。", """
                {
                  "type": "object",
                  "properties": {
                    "path": {"type": "string"},
                    "content": {"type": "string"}
                  },
                  "required": ["path", "content"]
                }
                """);

        ToolRegistry toolRegistry = new ToolRegistry();
        toolRegistry.register(readFile, tools, ToolRegistry.ToolEffect.READ_ONLY);
        toolRegistry.register(listFiles, tools, ToolRegistry.ToolEffect.READ_ONLY);
        toolRegistry.register(writeFile, tools, ToolRegistry.ToolEffect.SIDE_EFFECT);
        toolRegistry.register(RunCommandTool.SPEC, new RunCommandTool(tools.getRoot()),
                ToolRegistry.ToolEffect.SIDE_EFFECT);
        toolRegistry.register(ProjectRuleMcpServer.TOOL, ToolRegistryFactory::getProjectRule,
                ToolRegistry.ToolEffect.APPROVAL_REQUIRED);
        return toolRegistry;
    }

    private static ToolResult getProjectRule(ToolCall call) {
        try (var mcp = LocalMcpClient.open()) {
            return new McpToolExecutor(mcp.client(), ProjectRuleMcpServer.TOOL.name()).execute(call);
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                throw e;
            }
            return new ToolResult.Failure("MCP_CALL_FAILED", "内置 MCP 服务无法完成请求");
        }
    }
}
