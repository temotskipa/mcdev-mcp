package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public value class StdioServer implements AutoCloseable {
    private static final Duration TRANSPORT_STOP_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration EXECUTOR_STOP_TIMEOUT = Duration.ofSeconds(5);

    private final McpServer server;
    private final StdioMcpTransport transport;
    private final ExecutorService blockingExecutor;
    private final CountDownLatch inputClosed;
    private final AutoCloseable ownedRuntime;
    private final AtomicBoolean closed = new AtomicBoolean();

    private StdioServer(McpServer server, StdioMcpTransport transport, ExecutorService blockingExecutor, CountDownLatch inputClosed, AutoCloseable ownedRuntime) {
        this.server = server;
        this.transport = transport;
        this.blockingExecutor = blockingExecutor;
        this.inputClosed = inputClosed;
        this.ownedRuntime = ownedRuntime;
    }

    /**
     * Starts reading requests. The transport's lifetime ends when STDIN reaches its end or the server closes.
     */
    static StdioServer start(McpServer server, StdioMcpTransport transport, ExecutorService blockingExecutor, AutoCloseable ownedRuntime) {
        var inputClosed = new CountDownLatch(1);
        transport.start().subscribe(_ -> {
        }, _ -> inputClosed.countDown(), inputClosed::countDown);
        return new StdioServer(server, transport, blockingExecutor, inputClosed, ownedRuntime);
    }

    private static Throwable close(AutoCloseable closeable, Throwable failure) {
        try {
            closeable.close();
        } catch (Throwable exception) {
            return addFailure(failure, exception);
        }
        return failure;
    }

    private static Throwable closeExecutor(ExecutorService executor, Throwable failure) {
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

    private static Throwable addFailure(Throwable failure, Throwable closeFailure) {
        if (failure == null) {
            return closeFailure;
        }
        failure.addSuppressed(closeFailure);
        return failure;
    }

    public void awaitInputClosed() throws InterruptedException {
        inputClosed.await();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Throwable failure = null;
        try {
            server.closeGracefully();
        } catch (Throwable exception) {
            failure = exception;
        }
        try {
            transport.closeGracefully().block(TRANSPORT_STOP_TIMEOUT);
        } catch (Throwable exception) {
            failure = addFailure(failure, new IllegalStateException("STDIO MCP transport did not stop within " + TRANSPORT_STOP_TIMEOUT, exception));
        }
        failure = close(ownedRuntime, failure);
        failure = closeExecutor(blockingExecutor, failure);
        switch (failure) {
            case null -> {
            }
            case Error error -> throw error;
            case RuntimeException exception -> throw exception;
            default -> throw new IllegalStateException("Unable to close MCP server", failure);
        }
    }
}
