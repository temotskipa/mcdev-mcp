package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

public value class StdioServer implements AutoCloseable {
    private static final Duration TRANSPORT_STOP_TIMEOUT = Duration.ofSeconds(10);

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
            failure = ServerShutdown.addFailure(failure, new IllegalStateException("STDIO MCP transport did not stop within " + TRANSPORT_STOP_TIMEOUT, exception));
        }
        failure = ServerShutdown.close(ownedRuntime, failure);
        failure = ServerShutdown.closeExecutor(blockingExecutor, failure);
        ServerShutdown.rethrow(failure);
    }
}
