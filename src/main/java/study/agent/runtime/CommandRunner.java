package study.agent.runtime;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;

public class CommandRunner {
    public record CommandResult(
            Integer exitCode,
            boolean timedOut,
            String output,
            boolean truncated
    ) {}

    CommandResult run(List<String> argv, Path workspace, Duration timeout)
            throws IOException, InterruptedException {
        Process process = new ProcessBuilder(argv)
                .directory(workspace.toFile())
                .redirectErrorStream(true)
                .start();

        FutureTask<CapturedOutput> outputTask = new FutureTask<>(
                () -> captureOutput(
                        process.inputReader(StandardCharsets.UTF_8), 16_384)
        );

        try {
            boolean timedOut = !waitForExit(process, outputTask, timeout);
            if (timedOut) {
                stopProcessTree(process);
            }
            Integer exitCode = timedOut ? null : process.exitValue();

            try {
                CapturedOutput captured = outputTask.get(1, SECONDS);
                return new CommandResult(
                        exitCode, timedOut, captured.text(), captured.truncated());
            } catch (TimeoutException e) {
                return new CommandResult(exitCode, timedOut, "", true);
            } catch (ExecutionException e) {
                if (timedOut && e.getCause() instanceof IOException) {
                    return new CommandResult(null, true, "", true);
                }
                throw new IOException("读取子进程输出失败", e.getCause());
            }
        } finally {
            outputTask.cancel(true);
        }
    }

    private boolean waitForExit(Process process, FutureTask<CapturedOutput> outputTask, Duration timeout)
            throws IOException, InterruptedException {
        try {
            process.getOutputStream().close();
            Thread.ofVirtual().start(outputTask);
            return process.waitFor(timeout.toMillis(), MILLISECONDS);
        } catch (IOException | InterruptedException | RuntimeException failure) {
            try {
                if (process.isAlive()) {
                    stopProcessTree(process);
                }
            } catch (InterruptedException | RuntimeException cleanupFailure) {
                cleanupFailure.addSuppressed(failure);
                if (failure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                throw cleanupFailure;
            }
            throw failure;
        }
    }

    private void stopProcessTree(Process process) throws InterruptedException {
        // Once the parent exits, its children may no longer be discoverable through it.
        List<ProcessHandle> descendants = process.descendants().toList();
        List<CompletableFuture<?>> exits = new ArrayList<>(descendants.size() + 1);
        exits.add(process.onExit());
        for (ProcessHandle descendant : descendants) {
            exits.add(descendant.onExit());
        }

        process.destroyForcibly();
        for (ProcessHandle descendant : descendants) {
            descendant.destroyForcibly();
        }

        try {
            CompletableFuture.allOf(exits.toArray(CompletableFuture<?>[]::new)).get(2, SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("无法确认命令进程及其后代已退出", e);
        }
    }

    private record CapturedOutput(String text, boolean truncated) {}

    private CapturedOutput captureOutput(BufferedReader reader, int limit)
            throws IOException {
        char[] buffer = new char[4096];
        StringBuilder text = new StringBuilder();
        boolean truncated = false;
        int n;

        try (reader) {
            while ((n = reader.read(buffer)) != -1) {
                int keep = Math.min(n, limit - text.length());
                text.append(buffer, 0, keep);
                truncated |= keep < n;
            }
        }

        return new CapturedOutput(text.toString(), truncated);
    }
}
