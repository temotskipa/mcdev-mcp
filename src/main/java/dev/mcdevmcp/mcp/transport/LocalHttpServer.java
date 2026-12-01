package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.jetty.ee11.servlet.FilterHolder;
import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.servlet.ServletHolder;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.VirtualThreads;
import org.eclipse.jetty.util.thread.QueuedThreadPool;

import java.io.IOException;
import java.net.BindException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Serves MCP over HTTP on the loopback interface, so one server process can answer every client the user
 * runs. The stateless protocol carries everything a request needs in the request itself, so clients share
 * nothing but the server's state.
 * <p>
 * Only the user's own clients get in: the socket listens on 127.0.0.1 alone, every request must present the
 * access token, a {@code Host} header naming another host is refused (DNS rebinding) and so is any request a
 * browser sends from a web page ({@code Origin}). The same holds for the one path beside the MCP endpoint,
 * which stops the server for {@code mcdev-mcp stop}.
 */
public value class LocalHttpServer implements AutoCloseable {
    static final String ENDPOINT = "/mcp";
    static final String SHUTDOWN = "/shutdown";
    private static final String LOOPBACK = "127.0.0.1";
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(10);

    private final Server jetty;
    private final HttpServletMcpTransport transport;
    private final ExecutorService blockingExecutor;
    private final AutoCloseable ownedRuntime;
    private final URI endpoint;
    private final AtomicBoolean closed = new AtomicBoolean();

    private LocalHttpServer(Server jetty, HttpServletMcpTransport transport, ExecutorService blockingExecutor, AutoCloseable ownedRuntime, URI endpoint) {
        this.jetty = jetty;
        this.transport = transport;
        this.blockingExecutor = blockingExecutor;
        this.ownedRuntime = ownedRuntime;
        this.endpoint = endpoint;
    }

    /**
     * Binds the port and starts answering. Port 0 picks a free port; {@link #endpoint()} names the one bound.
     */
    static LocalHttpServer start(McpServer server, McpJsonMapper mapper, int port, AccessToken token, ExecutorService blockingExecutor, AutoCloseable ownedRuntime) throws IOException {
        var validator = DefaultServerTransportSecurityValidator.builder().allowedHosts(List.of(LOOPBACK + ":*", "localhost:*")).build();
        var transport = HttpServletMcpTransport.builder(server).jsonMapper(mapper).endpoint(ENDPOINT).httpHeaderValidator(validator).build();

        var threads = new QueuedThreadPool();
        threads.setName("mcdev-http");
        threads.setVirtualThreadsExecutor(VirtualThreads.getNamedVirtualThreadsExecutor("mcdev-http-request"));
        var jetty = new Server(threads);
        jetty.setStopTimeout(STOP_TIMEOUT.toMillis());

        var http = new HttpConfiguration();
        http.setSendServerVersion(false);
        var connector = new ServerConnector(jetty, new HttpConnectionFactory(http));
        connector.setHost(LOOPBACK);
        connector.setPort(port);
        // On Windows an address reused this way can be bound by a second process, which would then take
        // connections meant for this one. Elsewhere it only lets a restart bind past old connections.
        connector.setReuseAddress(!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win"));
        jetty.addConnector(connector);

        var context = new ServletContextHandler();
        context.setContextPath("/");
        var filter = new FilterHolder(new BearerTokenFilter(token));
        filter.setAsyncSupported(true);
        context.addFilter(filter, "/*", EnumSet.of(DispatcherType.REQUEST));
        var servlet = new ServletHolder("mcp", transport);
        servlet.setAsyncSupported(true);
        context.addServlet(servlet, ENDPOINT);
        context.addServlet(new ServletHolder("shutdown", new ShutdownServlet(validator, () -> stopAfterAnswering(jetty))), SHUTDOWN);
        jetty.setHandler(context);

        try {
            jetty.start();
        } catch (Exception exception) {
            stopAfterFailure(jetty, exception);
            if (exception.getCause() instanceof BindException || exception instanceof BindException) {
                throw new IOException("Port " + port + " on " + LOOPBACK + " is already in use; another mcdev-mcp server may be running", exception);
            }
            throw exception instanceof IOException io ? io : new IOException("Unable to start the HTTP server", exception);
        }
        return new LocalHttpServer(jetty, transport, blockingExecutor, ownedRuntime, jetty.getURI().resolve(ENDPOINT));
    }

    private static void stopAfterFailure(Server jetty, Exception failure) {
        try {
            jetty.stop();
        } catch (Exception stopFailure) {
            failure.addSuppressed(stopFailure);
        }
    }

    /**
     * Stops answering on another thread, since a stop from the request's own thread would wait for that
     * request to end. Whoever waits in {@link #awaitStopped()} then closes the rest.
     */
    private static void stopAfterAnswering(Server jetty) {
        Thread.ofPlatform().name("mcdev-http-stop").start(() -> {
            try {
                jetty.stop();
            } catch (Exception _) {
                // close() stops the server again and reports what fails.
            }
        });
    }

    /**
     * Asks the server whose MCP endpoint this is to stop, presenting the token it accepts. Returns whether it
     * agreed; it stops once it has answered.
     */
    public static boolean requestShutdown(URI endpoint, AccessToken token, Duration timeout) throws InterruptedException {
        var request = HttpRequest.newBuilder(endpoint.resolve(SHUTDOWN)).timeout(timeout).header("Authorization", token.authorization()).POST(HttpRequest.BodyPublishers.noBody()).build();
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(timeout).build()) {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == HttpServletResponse.SC_ACCEPTED;
        } catch (IOException _) {
            return false;
        }
    }

    public URI endpoint() {
        return endpoint;
    }

    /**
     * Blocks until the server has stopped, by {@link #close()} or at a client's request.
     */
    public void awaitStopped() throws InterruptedException {
        jetty.join();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Throwable failure = null;
        try {
            transport.closeGracefully();
        } catch (Throwable exception) {
            failure = exception;
        }
        try {
            jetty.stop();
        } catch (Throwable exception) {
            failure = ServerShutdown.addFailure(failure, exception);
        }
        failure = ServerShutdown.close(ownedRuntime, failure);
        failure = ServerShutdown.closeExecutor(blockingExecutor, failure);
        ServerShutdown.rethrow(failure);
    }
}
