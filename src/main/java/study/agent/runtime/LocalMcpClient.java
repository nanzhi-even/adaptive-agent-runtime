package study.agent.runtime;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

public class LocalMcpClient {
    static McpSyncClient create() {
        String javaExe = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        var parameters = ServerParameters.builder(javaExe)
                .args("-cp", System.getProperty("java.class.path"),
                        ProjectRuleMcpServer.class.getName())
                .build();

        return McpClient.sync(new StdioClientTransport(parameters, McpJsonDefaults.getMapper()))
                .initializationTimeout(Duration.ofSeconds(15))
                .requestTimeout(Duration.ofSeconds(5))
                .build();
    }

    public static void main(String[] args) {
        var client = create();
        try {
            client.initialize();
            System.out.println(client.listTools().tools().stream()
                    .map(McpSchema.Tool::name)
                    .toList());

            var result = client.callTool(McpSchema.CallToolRequest.builder("get_project_rule")
                    .arguments(Map.of("topic", "commit"))
                    .build());
            System.out.println(result.content());
        } finally {
            if (!client.closeGracefully()) {
                System.err.println("MCP 客户端关闭待确认");
            }
        }
    }
}
