package study.agent.runtime;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.Map;
import java.util.List;

public class ProjectRuleMcpServer {
    private static final Map<String, String> RULES =
            Map.of("commit", "提交说明要写清变更目的，规则编号 MAPLE-47");

    public static void main(String[] args) {
        var protocolOut = System.out;
        System.setOut(System.err);
        var mapper = McpJsonDefaults.getMapper();
        var transport = new StdioServerTransportProvider(mapper, System.in, protocolOut);

        var tool = McpSchema.Tool.builder("get_project_rule", mapper, """
                {
                  "type": "object",
                  "properties": {"topic": {"type": "string"}},
                  "required": ["topic"],
                  "additionalProperties": false
                }
                """)
                .description("查询项目规则。示例主题为 commit。")
                .build();

        McpServer.sync(transport)
                .serverInfo("project-rules", "0.1.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .toolCall(tool, (exchange, request) -> {
                    String topic = (String) request.arguments().get("topic");
                    String rule = RULES.get(topic);
                    return McpSchema.CallToolResult.builder()
                            .content(List.of(new McpSchema.TextContent(
                                    rule == null ? "未知规则主题 " + topic : rule)))
                            .isError(rule == null)
                            .build();
                })
                .build();
    }

}
