package study.agent.runtime.tool.command;

import study.agent.runtime.tool.ToolCall;
import study.agent.runtime.tool.ToolExecutor;
import study.agent.runtime.tool.ToolResult;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public final class RunCommandTool implements ToolExecutor {
        private static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
        private static final String UNKNOWN_COMMAND = "UNKNOWN_COMMAND";
        private static final String IO_ERROR = "IO_ERROR";
        private static final String COMMAND_TIMEOUT = "COMMAND_TIMEOUT";
        private static final String COMMAND_FAILED = "COMMAND_FAILED";

        public record CommandSpec(List<String> argv, Duration timeout) {
            public CommandSpec {
                argv = List.copyOf(argv);
            }
        }
        private final Path workspace;
        private final CommandRunner runner;
        private final Map<String, CommandSpec> commands;

        public RunCommandTool(Path workspace, CommandRunner runner,
                       Map<String, CommandSpec> commands) {
            this.workspace = workspace;
            this.runner = runner;
            this.commands = Map.copyOf(commands);
        }

        @Override
        public ToolResult execute(ToolCall call) {
            String commandId = call.arguments().get("commandId");
            if (commandId == null || commandId.isBlank()) {
                return new ToolResult.Failure(INVALID_ARGUMENT, "缺少 commandId");
            }

            CommandSpec spec = commands.get(commandId);
            if (spec == null) {
                return new ToolResult.Failure(
                        UNKNOWN_COMMAND, "未知命令 ID " + commandId);
            }

            CommandRunner.CommandResult result;
            try {
                result = runner.run(spec.argv(), workspace, spec.timeout());
            } catch (IOException e) {
                return new ToolResult.Failure(
                        IO_ERROR, "命令 I/O 失败 " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("命令执行被中断", e);
            }

            String output = result.output();
            if (result.truncated()) {
                output += "\n[输出不完整]";
            }
            if (result.timedOut()) {
                return new ToolResult.Failure(
                        COMMAND_TIMEOUT, "命令执行超时\n" + output);
            }

            String message = "退出码 " + result.exitCode() + "\n" + output;
            if (result.exitCode() == 0) {
                return new ToolResult.Success(message);
            }
            return new ToolResult.Failure(COMMAND_FAILED, message);
        }
}
