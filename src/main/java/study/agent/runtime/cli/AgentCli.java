package study.agent.runtime.cli;

import study.agent.runtime.app.LocalRuntimeFactory;
import study.agent.runtime.app.SessionService;
import study.agent.runtime.app.StandaloneTaskService;
import study.agent.runtime.checkpoint.FileCheckpointerStore;
import study.agent.runtime.session.FileSessionStore;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class AgentCli {
    private static final int MAX_MODEL_CALLS = 8;

    record CliArgs(String target, String argument, boolean allowWrite, boolean allowCommand, boolean allowMcp) {}

    public static void main(String[] args) throws IOException {
        Path dataDirectory = Path.of(System.getProperty("user.home"), ".adaptive-agent-runtime");
        if (args.length > 0 && "chat".equals(args[0])) {
            runChat(args, dataDirectory);
            return;
        }
        Optional<CliArgs> parsed = parseArgs(args);
        if (parsed.isEmpty()) {
            System.err.println("""
                    用法
                      AgentCli chat <工作区> 或 chat --session <会话ID>
                      AgentCli [--allow-write] [--allow-command] [--allow-mcp] <工作区目录> <任务文本>
                      AgentCli [--allow-write] [--allow-command] [--allow-mcp] resume <任务ID>
                    """);
            return;
        }

        CliArgs cliArgs = parsed.get();
        var tasks = new StandaloneTaskService(new FileCheckpointerStore(dataDirectory.resolve("checkpoints")),
                new LocalRuntimeFactory(dataDirectory), MAX_MODEL_CALLS);
        UUID taskId;
        if ("resume".equals(cliArgs.target())) {
            taskId = UUID.fromString(cliArgs.argument());
        } else {
            taskId = tasks.create(Path.of(cliArgs.target()), cliArgs.argument());
            System.out.println(taskId);
        }
        var answer = tasks.resume(taskId, cliArgs.allowWrite(), cliArgs.allowCommand(), cliArgs.allowMcp());
        if (answer.isPresent()) {
            System.out.println(answer.get());
        } else {
            System.err.println("找不到任务: " + taskId);
        }
    }

    static Optional<CliArgs> parseArgs(String[] args) {
        if (args == null) {
            return Optional.empty();
        }
        boolean allowWrite = false;
        boolean allowCommand = false;
        boolean allowMcp = false;
        List<String> positional = new ArrayList<>();
        for (String arg : args) {
            if ("--allow-write".equals(arg)) {
                allowWrite = true;
            } else if ("--allow-command".equals(arg)) {
                allowCommand = true;
            } else if ("--allow-mcp".equals(arg)){
                allowMcp = true;
            }
            else if (arg != null && arg.startsWith("--")) {
                return Optional.empty();
            } else {
                positional.add(arg);
            }
        }
        if (positional.size() != 2
                || positional.get(0) == null || positional.get(0).isBlank()
                || positional.get(1) == null || positional.get(1).isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new CliArgs(positional.get(0), positional.get(1), allowWrite, allowCommand, allowMcp));
    }

    private static void runChat(String[] args, Path dataDirectory) throws IOException {
        Path workspace = null;
        UUID sessionId = null;

        if (args.length == 3 && "--session".equals(args[1])) {
            try {
                sessionId = UUID.fromString(args[2]);
            } catch (IllegalArgumentException e) {
                System.err.println("会话 ID 格式无效，请输入 UUID");
                return;
            }
        } else if (args.length == 2 && !args[1].startsWith("--")) {
            workspace = Path.of(args[1]);
        } else {
            System.err.println("用法：chat <工作区> 或 chat --session <会话ID>");
            return;
        }

        Path sessionsDirectory = dataDirectory.resolve("sessions");
        var runtimes = new LocalRuntimeFactory(dataDirectory);
        var checkpoints = new FileCheckpointerStore(dataDirectory.resolve("checkpoints").resolve("sessions"));
        var service = new SessionService(runtimes::createForSession, MAX_MODEL_CALLS,
                new FileSessionStore(sessionsDirectory), sessionsDirectory, checkpoints);

        var input = new BufferedReader(new InputStreamReader(System.in));
        chatLoop(input, System.out, System.err, service, workspace, sessionId);
    }

    static void chatLoop(BufferedReader input, PrintStream output, PrintStream error,
                         SessionService service, Path workspace,
                         UUID sessionId) throws IOException {
        if (sessionId != null) {
            try {
                service.recoverCompletedTurn(sessionId).ifPresent(output::println);
            } catch (SessionService.SessionNotFoundException e) {
                error.println(chatErrorMessage(e));
                return;
            } catch (IOException | RuntimeException e) {
                error.println("无法恢复会话：" + chatErrorMessage(e));
            }
        }

        String line;
        while ((line = input.readLine()) != null) {
            if ("/exit".equals(line.strip())) {
                break;
            }
            if (line.isBlank()) {
                continue;
            }
            try {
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
