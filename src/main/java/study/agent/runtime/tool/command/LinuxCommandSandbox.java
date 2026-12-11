package study.agent.runtime.tool.command;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

final class LinuxCommandSandbox {
    static final String READY = "ADAPTIVE_SANDBOX_READY";
    private final CommandRunner runner;

    LinuxCommandSandbox(CommandRunner runner) {
        this.runner = runner;
    }

    CommandRunner.CommandResult run(Path workspace, String commandId, Duration limit)
            throws IOException, InterruptedException {
        var argv = new ArrayList<String>();
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            String systemRoot = System.getenv("SystemRoot");
            if (systemRoot == null) {
                throw new IOException("无法定位 WSL 启动器");
            }
            String wsl = Path.of(systemRoot, "System32", "wsl.exe").toString();
            argv.addAll(List.of(wsl, "--cd", workspace.toString(), "--exec"));
        } else if (!os.equals("linux")) {
            throw new IOException("当前平台没有可用的命令沙箱");
        }

        // Only trusted launch arguments and the validated preset ID cross the WSL boundary.
        argv.addAll(List.of("/usr/bin/env", "-i", "PATH=/usr/bin:/bin",
                "/usr/bin/timeout", "--kill-after=2s", limit.toSeconds() + "s",
                "/usr/bin/unshare", "--map-root-user", "--mount", "--propagation", "private",
                "--pid", "--fork", "--kill-child", "--net", "--ipc",
                "/bin/sh", "-c", "printf %s $1 | base64 -d | /bin/sh -s -- $2", "agent-sandbox",
                bootstrap(), commandId));
        return runner.run(argv, workspace, limit.plusSeconds(25));
    }

    private static String bootstrap() throws IOException {
        try (var script = LinuxCommandSandbox.class.getResourceAsStream("/linux-command-sandbox.sh")) {
            if (script == null) {
                throw new IOException("命令沙箱缺少启动脚本");
            }
            // Encoding also keeps Windows argument quoting away from the shell script body.
            String body = new String(script.readAllBytes(), StandardCharsets.UTF_8);
            return Base64.getEncoder().encodeToString(
                    body.replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8));
        }
    }
}
