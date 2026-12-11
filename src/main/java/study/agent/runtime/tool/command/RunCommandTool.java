package study.agent.runtime.tool.command;

import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolExecutor;
import study.agent.runtime.tool.ToolResult;
import study.agent.runtime.tool.ToolSpec;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

public final class RunCommandTool implements ToolExecutor {
    public static final ToolSpec SPEC = new ToolSpec("run_command",
            "授权后在隔离环境运行命令。java_version 查看沙箱 Java 版本，maven_test 在工作区副本中离线测试。",
            """
            {
              "type": "object",
              "properties": {"commandId": {"type": "string", "enum": ["java_version", "maven_test"]}},
              "required": ["commandId"],
              "additionalProperties": false
            }
            """);
    private static final Map<String, Duration> LIMITS = Map.of(
            "java_version", Duration.ofSeconds(10), "maven_test", Duration.ofMinutes(2));
    private final Path workspace;
    private final LinuxCommandSandbox sandbox;

    public RunCommandTool(Path workspace) {
        this(workspace, new CommandRunner());
    }

    RunCommandTool(Path workspace, CommandRunner runner) {
        this.workspace = workspace;
        this.sandbox = new LinuxCommandSandbox(runner);
    }

    @Override
    public ToolResult execute(ToolCall call) {
        String commandId = call.arguments().get("commandId");
        if (commandId == null || commandId.isBlank()) {
            return new ToolResult.Failure("INVALID_ARGUMENT", "缺少 commandId");
        }
        Duration limit = LIMITS.get(commandId);
        if (limit == null) {
            return new ToolResult.Failure("UNKNOWN_COMMAND", "未知命令 ID " + commandId);
        }

        CommandRunner.CommandResult result;
        try {
            result = sandbox.run(workspace, commandId, limit);
        } catch (IOException e) {
            return sandboxUnavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("命令执行被中断", e);
        }

        int marker = result.output().indexOf(LinuxCommandSandbox.READY + "\n");
        if (result.timedOut()) {
            throw new IllegalStateException("无法确认命令沙箱已退出");
        }
        if (marker < 0) {
            return sandboxUnavailable();
        }
        String output = result.output().substring(marker + LinuxCommandSandbox.READY.length() + 1);
        if (result.truncated()) {
            output += "\n[输出不完整]";
        }
        if (result.exitCode() == 124) {
            return new ToolResult.Failure("COMMAND_TIMEOUT", "沙箱命令执行超时\n" + output);
        }
        String message = "退出码 " + result.exitCode() + "\n" + output;
        return result.exitCode() == 0
                ? new ToolResult.Success(message)
                : new ToolResult.Failure("COMMAND_FAILED", message);
    }

    private ToolResult sandboxUnavailable() {
        return new ToolResult.Failure("SANDBOX_UNAVAILABLE",
                "未能启动隔离环境，请检查 Linux 或 WSL 2 的用户命名空间和所需工具");
    }
}
