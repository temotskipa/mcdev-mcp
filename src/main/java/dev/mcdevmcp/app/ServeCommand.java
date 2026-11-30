package dev.mcdevmcp.app;

import dev.mcdevmcp.mcp.McpServerFactory;
import dev.mcdevmcp.mcp.transport.AccessToken;
import dev.mcdevmcp.storage.ConfigPaths;
import dev.mcdevmcp.support.AppEnvironment;
import dev.mcdevmcp.support.AppVersion;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

import java.nio.file.Path;
import java.util.concurrent.Callable;

@Command(name = "serve", description = "Start the MCP server over stdio, or over HTTP to serve several clients at once")
public final class ServeCommand implements Callable<Integer> {
    static final int DEFAULT_PORT = 47320;

    @Option(names = "--http", description = "Serve MCP over HTTP on 127.0.0.1 instead of stdio; clients authenticate with the token in the HTTP token file")
    private boolean http;

    @Option(names = "--port", description = "HTTP port, 0 for any free port (default: " + DEFAULT_PORT + ")")
    private Integer port;

    @Spec
    private CommandSpec spec;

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
        Path tokenFile = ConfigPaths.forEnvironment(System.getProperty("os.name"), environment.values(), Path.of(System.getProperty("user.home"))).httpToken();
        AccessToken token = AccessToken.loadOrCreate(tokenFile);
        try (var factory = new McpServerFactory(environment);
             var server = factory.startHttp(chosen, token)) {
            Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("mcdev-http-shutdown").unstarted(server::close));
            StartupCache.refresh();
            var err = spec.commandLine().getErr();
            err.println("mcdev-mcp " + AppVersion.current() + " is serving MCP at " + server.endpoint());
            err.println("Clients authenticate with the bearer token in " + tokenFile);
            err.flush();
            server.awaitStopped();
            return 0;
        }
    }
}
