package study.agent.runtime.tool.mcp;

import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolExecutor;
import study.agent.runtime.tool.ToolResult;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeoutException;

public class McpToolExecutor implements ToolExecutor{
    private static final String MCP_TOOL_ERROR = "MCP_TOOL_ERROR";
    private static final String MCP_CALL_FAILED = "MCP_CALL_FAILED";
    private static final String MCP_TIMEOUT = "MCP_TIMEOUT";

    private McpSyncClient client;
    private String serverToolName;

    public McpToolExecutor(McpSyncClient client, String serverToolName){
        this.client = client;
        this.serverToolName = serverToolName;
    }



    @Override
    public ToolResult execute(ToolCall call) {
        Map<String, Object> arguments = new LinkedHashMap<String, Object>(call.arguments());
        var request = new McpSchema.CallToolRequest(serverToolName,arguments);

        McpSchema.CallToolResult result = null;
        try {
            result = client.callTool(request);
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) throw e;

            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof TimeoutException) {
                    return new ToolResult.Failure(
                            MCP_TIMEOUT,
                            "等待 MCP 工具 " + serverToolName + " 响应超时");
                }
            }

            return new ToolResult.Failure(
                    MCP_CALL_FAILED,
                    "MCP 工具 " + serverToolName + " 调用失败，原因是 " + e.getMessage());
        }

        var items = result.content();
        if (!items.isEmpty()){
        var texts = new ArrayList<String>();
        for (var item : result.content()) {
            if (item instanceof McpSchema.TextContent text) {
                texts.add(text.text());
            }
        }
        String content = String.join("\n", texts);
        if (Boolean.TRUE.equals(result.isError()))return new ToolResult.Failure(MCP_TOOL_ERROR,content);
        return new ToolResult.Success(content);

        }
            return new ToolResult.Failure(MCP_CALL_FAILED,
                    "MCP 工具 " + serverToolName + " 未返回预期的文本结果");
    }
}
