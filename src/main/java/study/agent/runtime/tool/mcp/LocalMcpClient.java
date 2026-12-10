package study.agent.runtime.tool.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

public final class LocalMcpClient implements AutoCloseable {
    private final McpSyncClient mcpSyncClient;
    private boolean closed;

    private LocalMcpClient(McpSyncClient mcpSyncClient) {
        this.mcpSyncClient = mcpSyncClient;
    }

    private static McpSyncClient create() {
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

    public static LocalMcpClient open(boolean enabled) {
        return open(enabled, LocalMcpClient::create);
    }

    static LocalMcpClient open(boolean enabled, Supplier<McpSyncClient> clientFactory) {
        LocalMcpClient resource = new LocalMcpClient(enabled ? clientFactory.get() : null);
        if (!enabled) {
            return resource;
        }

        try {
            resource.mcpSyncClient.initialize();
            return resource;
        } catch (RuntimeException | Error failure) {
            try (resource) {
                throw failure;
            }
        }
    }

    public McpSyncClient clientOrNull() {
        return mcpSyncClient;
    }

    @Override
    public void close() {
        if (closed || mcpSyncClient == null) {
            return;
        }
        closed = true;
        if (!mcpSyncClient.closeGracefully()) {
            System.err.println("本地 MCP 客户端关闭待确认");
            mcpSyncClient.close();
        }
    }

    public static void main(String[] args) {
        try (var resource = open(true)) {
            var client = resource.clientOrNull();
            System.out.println(client.listTools().tools().stream()
                    .map(McpSchema.Tool::name)
                    .toList());

            var result = client.callTool(McpSchema.CallToolRequest.builder("get_project_rule")
                    .arguments(Map.of("topic", "commit"))
                    .build());
            System.out.println(result.content());
        }
    }
}
