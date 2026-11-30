package dev.mcdevmcp.mcp.transport;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The closing steps the transports share: each step runs even when an earlier one failed, and the first
 * failure is reported with the later ones suppressed.
 */
final class ServerShutdown {
    private static final Duration EXECUTOR_STOP_TIMEOUT = Duration.ofSeconds(5);

    private ServerShutdown() {
    }

    static Throwable close(AutoCloseable closeable, Throwable failure) {
        try {
            closeable.close();
        } catch (Throwable exception) {
            return addFailure(failure, exception);
        }
        return failure;
    }

    static Throwable closeExecutor(ExecutorService executor, Throwable failure) {
        executor.shutdown();
        boolean interrupted = false;
        try {
            if (!executor.awaitTermination(EXECUTOR_STOP_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS)) {
                executor.shutdownNow();
                if (!executor.awaitTermination(EXECUTOR_STOP_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS)) {
                    failure = addFailure(failure, new IllegalStateException("MCP blocking executor did not stop"));
                }
            }
        } catch (InterruptedException exception) {
            interrupted = true;
            executor.shutdownNow();
            failure = addFailure(failure, new IllegalStateException("Interrupted while stopping MCP blocking executor", exception));
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return failure;
    }

    static Throwable addFailure(Throwable failure, Throwable closeFailure) {
        if (failure == null) {
            return closeFailure;
        }
        failure.addSuppressed(closeFailure);
        return failure;
    }

    static void rethrow(Throwable failure) {
        switch (failure) {
            case null -> {
            }
            case Error error -> throw error;
            case RuntimeException exception -> throw exception;
            default -> throw new IllegalStateException("Unable to close MCP server", failure);
        }
    }
}
