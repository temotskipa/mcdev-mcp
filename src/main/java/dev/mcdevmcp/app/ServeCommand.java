package dev.mcdevmcp.app;

import dev.mcdevmcp.mcp.McpServerFactory;
import dev.mcdevmcp.mcp.transport.AccessToken;
import dev.mcdevmcp.mcp.transport.HttpServerRecord;
import dev.mcdevmcp.storage.ConfigPaths;
import dev.mcdevmcp.support.AppEnvironment;
import dev.mcdevmcp.support.AppVersion;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

@Command(name = "serve", description = "Start the MCP server over stdio, or over HTTP to serve several clients at once")
public final class ServeCommand implements Callable<Integer> {
    static final int DEFAULT_PORT = 47320;

    @Option(names = "--http", description = "Serve MCP over HTTP on 127.0.0.1 instead of stdio; clients authenticate with the token in the HTTP token file")
    private boolean http;

    @Option(names = "--port", description = "HTTP port, 0 for any free port (default: " + DEFAULT_PORT + ")")
    private Integer port;

    @Spec
    private CommandSpec spec;

    static ConfigPaths configPaths(AppEnvironment environment) {
        return ConfigPaths.forEnvironment(System.getProperty("os.name"), environment.values(), Path.of(System.getProperty("user.home")));
    }

    private static String describe(Exception failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    @Override
    public Integer call() throws Exception {
        if (!http) {
            if (port != null) {
                throw new ParameterException(spec.commandLine(), "--port needs --http");
            }
            return serveStdio();
        }
        int chosen = port == null ? DEFAULT_PORT : port;
        if (chosen < 0 || chosen > 65535) {
            throw new ParameterException(spec.commandLine(), "--port must be between 0 and 65535: " + chosen);
        }
        return serveHttp(chosen);
    }

    private int serveStdio() throws Exception {
        try (var factory = new McpServerFactory(AppEnvironment.system());
             var server = factory.startStdio(System.in, System.out)) {
            StartupCache.refresh();
            server.awaitInputClosed();
            return 0;
        }
    }

    private int serveHttp(int chosen) throws Exception {
        AppEnvironment environment = AppEnvironment.system();
        ConfigPaths config = configPaths(environment);
        var log = new HttpServerLog(config.httpServerLog());
        try {
            return serveHttp(chosen, environment, config, log);
        } catch (Exception failure) {
            log.write("Could not serve MCP: " + describe(failure));
            throw failure;
        }
    }

    private int serveHttp(int chosen, AppEnvironment environment, ConfigPaths config, HttpServerLog log) throws Exception {
        Path recordFile = config.httpServer();
        Optional<HttpServerRecord> running = HttpServerRecord.running(recordFile);
        if (running.isPresent()) {
            throw new IOException("mcdev-mcp is already serving MCP at " + running.get().endpoint() + " (process " + running.get().pid() + "); stop it with mcdev-mcp stop first");
        }
        AccessToken token = AccessToken.loadOrCreate(config.httpToken());
        try (var factory = new McpServerFactory(environment);
             var server = factory.startHttp(chosen, token)) {
            var record = HttpServerRecord.ofCurrentProcess(server.endpoint(), AppVersion.current());
            record.write(recordFile);
            var finished = new AtomicBoolean();
            Runnable finish = () -> {
                if (finished.compareAndSet(false, true)) {
                    record.deleteIfCurrent(recordFile);
                    log.write("Stopped serving MCP at " + server.endpoint());
                }
            };
            Runnable close = server::close;
            Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("mcdev-http-shutdown").unstarted(() -> {
                close.run();
                finish.run();
            }));
            StartupCache.refresh();
            String serving = "mcdev-mcp " + AppVersion.current() + " is serving MCP at " + server.endpoint();
            log.write(serving);
            var err = spec.commandLine().getErr();
            err.println(serving);
            err.println("Clients authenticate with the bearer token in " + config.httpToken());
            err.flush();
            server.awaitStopped();
            finish.run();
            return 0;
        }
    }
}
