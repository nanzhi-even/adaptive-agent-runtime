package study.agent.runtime.cli;

import study.agent.runtime.app.LocalTurnRunner;
import study.agent.runtime.app.SessionService;
import study.agent.runtime.checkpoint.FileCheckpointerStore;
import study.agent.runtime.model.DeepSeekModelFactory;
import study.agent.runtime.session.FileSessionStore;
import study.agent.runtime.tool.ToolCall;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.UUID;

public final class AgentCli {
    private static final int MAX_MODEL_CALLS = 8;

    record CliArgs(Path workspace, UUID sessionId) {}

    public static void main(String[] args) throws IOException {
        CliArgs cliArgs;
        try {
            cliArgs = parseArgs(args);
        } catch (IllegalArgumentException e) {
            System.err.println(chatErrorMessage(e));
            System.err.println("""
                    用法
                      AgentCli chat <工作区>
                      AgentCli chat --session <会话ID>
                    会话命令
                      /exit 退出
                      /abandon <任务ID> 结束已核对的待确认轮次
                    """);
            return;
        }

        Path dataDirectory = Path.of(System.getProperty("user.home"), ".adaptive-agent-runtime");
        Path sessionsDirectory = dataDirectory.resolve("sessions");
        var input = new BufferedReader(new InputStreamReader(System.in));
        var runner = new LocalTurnRunner(dataDirectory, DeepSeekModelFactory.lazy(),
                (workspace, call) -> confirmTool(input, System.out, workspace, call));
        var checkpoints = new FileCheckpointerStore(dataDirectory.resolve("checkpoints").resolve("sessions"));
        var service = new SessionService(runner, MAX_MODEL_CALLS,
                new FileSessionStore(sessionsDirectory), sessionsDirectory, checkpoints);

        chatLoop(input, System.out, System.err, service, cliArgs.workspace(), cliArgs.sessionId());
    }

    static CliArgs parseArgs(String[] args) {
        if (args.length == 0 || !"chat".equals(args[0])) {
            throw new IllegalArgumentException("请使用 chat 打开或恢复会话");
        }

        if (args.length == 3 && "--session".equals(args[1])) {
            UUID sessionId;
            try {
                sessionId = UUID.fromString(args[2]);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("会话 ID 格式无效，请输入 UUID", e);
            }
            return new CliArgs(null, sessionId);
        }
        if (args.length == 2 && !args[1].isBlank() && !args[1].startsWith("--")) {
            return new CliArgs(Path.of(args[1]), null);
        }
        throw new IllegalArgumentException("请提供工作区或要打开的会话 ID");
    }

    static boolean confirmTool(BufferedReader input, PrintStream output, Path workspace, ToolCall call) {
        output.println("请求授权 " + call.name() + "，工作区 " + displayValue(workspace.toString()));
        call.arguments().forEach((name, value) -> {
            String text = String.valueOf(value);
            if ("content".equals(name) && text.length() > 500) {
                text = text.substring(0, 500) + "…（共 " + text.length() + " 个字符）";
            }
            output.println("  " + displayValue(name) + " = " + displayValue(text));
        });
        output.print("仅批准本次调用？输入 y 批准，其他输入拒绝 [y/N] ");
        output.flush();
        try {
            String response = input.readLine();
            return response != null && "y".equalsIgnoreCase(response.strip());
        } catch (IOException e) {
            return false;
        }
    }

    private static String displayValue(String value) {
        return value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ");
    }

    static void chatLoop(BufferedReader input, PrintStream output, PrintStream error,
                         SessionService service, Path workspace,
                         UUID sessionId) throws IOException {
        if (sessionId != null) {
            try {
                service.recoverActiveTurn(sessionId).ifPresent(output::println);
            } catch (SessionService.SessionNotFoundException e) {
                error.println(chatErrorMessage(e));
                return;
            } catch (IOException | RuntimeException e) {
                error.println("无法恢复会话：" + chatErrorMessage(e));
            }
        }

        String line;
        while ((line = input.readLine()) != null) {
            String command = line.strip();
            if ("/exit".equals(command)) {
                break;
            }
            if (command.isEmpty()) {
                continue;
            }
            try {
                if (command.equals("/abandon") || command.startsWith("/abandon ")) {
                    if (sessionId == null) {
                        throw new IllegalStateException("请先打开待核对轮所属的会话");
                    }
                    UUID taskId = UUID.fromString(command.substring("/abandon".length()).strip());
                    service.abandonPendingTurn(sessionId, taskId);
                    output.println("已结束待核对轮 " + taskId);
                    continue;
                }
                if (sessionId == null) {
                    sessionId = service.createSession(workspace);
                    output.println("会话 ID：" + sessionId);
                }
                output.println(service.send(sessionId, line));
            } catch (IOException | RuntimeException e) {
                error.println("本轮执行失败：" + chatErrorMessage(e));
            }
        }
    }

    private static String chatErrorMessage(Exception cause) {
        String message = cause.getMessage();
        if (message == null || message.isBlank()) {
            return cause.getClass().getSimpleName();
        }
        return message.strip().lines().findFirst().orElse(cause.getClass().getSimpleName());
    }
}
