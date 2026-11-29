package dev.jtriage.exec;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Runs an external process, capturing stdout/stderr with a hard timeout. */
public final class ProcessRunner {

    private static final long TIMEOUT_SECONDS = 120;

    private ProcessRunner() {
    }

    public static String run(List<String> argv) {
        Process process;
        try {
            process = new ProcessBuilder(argv).start();
        } catch (IOException e) {
            throw new CommandFailedException(
                    "Failed to start '" + argv.getFirst() + "': " + e.getMessage(), e);
        }
        // Drain both streams concurrently so a full pipe buffer cannot deadlock the child.
        CompletableFuture<String> stdout = readAsync(process.getInputStream());
        CompletableFuture<String> stderr = readAsync(process.getErrorStream());
        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new CommandFailedException(
                        "Command timed out after " + TIMEOUT_SECONDS + "s: " + String.join(" ", argv));
            }
            String out = stdout.get(10, TimeUnit.SECONDS);
            String err = stderr.get(10, TimeUnit.SECONDS);
            if (process.exitValue() != 0) {
                String detail = !err.isBlank() ? err.strip() : out.strip();
                throw new CommandFailedException("Command failed (exit " + process.exitValue() + "): "
                        + String.join(" ", argv) + (detail.isBlank() ? "" : "\n" + detail));
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new CommandFailedException("Interrupted while running: " + String.join(" ", argv), e);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new CommandFailedException("Failed reading output of: " + String.join(" ", argv), e);
        }
    }

    private static CompletableFuture<String> readAsync(InputStream in) {
        return CompletableFuture.supplyAsync(() -> {
            try (in) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
