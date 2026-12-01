package dev.mcdevmcp.app;

import dev.mcdevmcp.mcp.transport.AccessToken;
import dev.mcdevmcp.mcp.transport.HttpServerRecord;
import dev.mcdevmcp.mcp.transport.LocalHttpServer;
import dev.mcdevmcp.storage.ConfigPaths;
import dev.mcdevmcp.support.AppEnvironment;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Stops the HTTP server that {@code serve --http} started and returns once its processes have ended, so that
 * an installer can replace the files they ran from. A server that does not stop when asked is ended.
 */
@Command(name = "stop", description = "Stop the HTTP server that serve --http started")
public final class StopCommand implements Callable<Integer> {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    // A stopping server waits up to ten seconds for open requests and five for running tool calls.
    private static final Duration EXIT_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration FORCED_EXIT_TIMEOUT = Duration.ofSeconds(10);

    @Spec
    private CommandSpec spec;

    private static Optional<AccessToken> token(ConfigPaths config) {
        try {
            return AccessToken.read(config.httpToken());
        } catch (IOException _) {
            // Without a token the server cannot be asked, only ended.
            return Optional.empty();
        }
    }

    private static boolean awaitExit(List<ProcessHandle> processes, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        for (ProcessHandle process : processes) {
            try {
                process.onExit().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException _) {
                return false;
            } catch (ExecutionException failure) {
                throw new IllegalStateException("Unable to wait for process " + process.pid(), failure);
            }
        }
        return true;
    }

    @Override
    public Integer call() throws Exception {
        ConfigPaths config = ServeCommand.configPaths(AppEnvironment.system());
        Path recordFile = config.httpServer();
        var out = spec.commandLine().getOut();
        Optional<HttpServerRecord> recorded = HttpServerRecord.read(recordFile);
        List<ProcessHandle> processes = recorded.map(HttpServerRecord::processes).orElseGet(List::of);
        if (recorded.isEmpty() || processes.isEmpty()) {
            recorded.ifPresent(record -> record.deleteIfCurrent(recordFile));
            out.println("No mcdev-mcp HTTP server is running");
            return 0;
        }
        HttpServerRecord record = recorded.get();
        Optional<AccessToken> token = token(config);
        if (token.isPresent() && LocalHttpServer.requestShutdown(record.endpoint(), token.get(), REQUEST_TIMEOUT) && awaitExit(processes, EXIT_TIMEOUT)) {
            out.println("Stopped the mcdev-mcp HTTP server at " + record.endpoint());
            return 0;
        }
        processes.getFirst().destroyForcibly();
        if (!awaitExit(processes, FORCED_EXIT_TIMEOUT)) {
            spec.commandLine().getErr().println("Process " + record.pid() + " of the mcdev-mcp HTTP server at " + record.endpoint() + " did not end");
            return 1;
        }
        record.deleteIfCurrent(recordFile);
        out.println("Ended the mcdev-mcp HTTP server at " + record.endpoint() + " (process " + record.pid() + "), which did not stop when asked");
        return 0;
    }
}
