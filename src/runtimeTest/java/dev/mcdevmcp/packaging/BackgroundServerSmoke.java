package dev.mcdevmcp.packaging;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.modern.McpHttp.Headers;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.MetaKeys;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static dev.mcdevmcp.packaging.PackagedLauncher.APPLICATION;
import static dev.mcdevmcp.packaging.PackagedLauncher.require;

/**
 * Exercises the Windows launcher the installer starts at logon: with no console it must serve MCP over HTTP,
 * record where it serves, log it, and end when {@code stop} asks it to.
 */
final class BackgroundServerSmoke {
    static final String LAUNCHER = APPLICATION + "-server";
    private static final Duration START_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration CHECK_INTERVAL = Duration.ofSeconds(1);
    private static final McpJsonMapper JSON = McpJsonDefaults.getMapper();
    private static final TypeRef<Map<String, ?>> FIELDS = new TypeRef<>() {
    };

    private BackgroundServerSmoke() {
    }

    static void run(Path work, Path installation) throws Exception {
        Path image = installation.resolve(APPLICATION);
        Path background = image.resolve(LAUNCHER + ".exe");
        require(Files.isRegularFile(background), "The image has no background launcher: " + background);
        Path settings = work.resolve("user").resolve(APPLICATION);
        Path record = settings.resolve("http-server.json");
        // Port 0 keeps the check off the port a server of this machine's user may hold.
        var builder = PackagedLauncher.command(work, List.of(background.toString(), "serve", "--http", "--port", "0")).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        try (var server = builder.start()) {
            try {
                URI endpoint = awaitEndpoint(record, server);
                discover(endpoint, Files.readString(settings.resolve("http-token"), StandardCharsets.US_ASCII).strip());
                String stopped = stop(work, image.resolve(APPLICATION + ".exe"));
                require(stopped.contains("Stopped the mcdev-mcp HTTP server at " + endpoint), "stop did not report stopping the server: " + stopped);
                require(server.waitFor(STOP_TIMEOUT), "The background server outlived stop");
                require(Files.notExists(record), "The background server left its record behind: " + record);
                String log = Files.readString(settings.resolve("http-server.log"), StandardCharsets.UTF_8);
                require(log.contains("is serving MCP at " + endpoint) && log.contains("Stopped serving MCP at " + endpoint), "The server log does not show it serving and stopping: " + log);
            } finally {
                if (server.isAlive()) {
                    server.destroyForcibly();
                    server.waitFor(STOP_TIMEOUT);
                }
            }
        }
        System.out.println("The background launcher served MCP over HTTP without a console and ended when stop asked it to.");
    }

    /**
     * Waits for the record the server publishes once it serves, looking again whenever the settings directory
     * changes and at least once a second, so that a server that ended without serving is noticed.
     */
    private static URI awaitEndpoint(Path record, Process server) throws Exception {
        Files.createDirectories(record.getParent());
        try (var watcher = record.getFileSystem().newWatchService()) {
            record.getParent().register(watcher, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY);
            long deadline = System.nanoTime() + START_TIMEOUT.toNanos();
            Optional<URI> endpoint = endpoint(record);
            while (endpoint.isEmpty()) {
                long remaining = deadline - System.nanoTime();
                require(remaining > 0, "The background server did not record an endpoint within " + START_TIMEOUT.toSeconds() + " seconds");
                if (!server.isAlive()) {
                    throw new IllegalStateException("The background server ended before it served, with exit code " + server.exitValue());
                }
                var key = watcher.poll(Math.min(remaining, CHECK_INTERVAL.toNanos()), TimeUnit.NANOSECONDS);
                if (key != null) {
                    key.pollEvents();
                    key.reset();
                }
                endpoint = endpoint(record);
            }
            return endpoint.get();
        }
    }

    // The server publishes the record by renaming a finished file, so a record that exists is complete.
    private static Optional<URI> endpoint(Path record) throws IOException {
        if (Files.notExists(record)) {
            return Optional.empty();
        }
        Map<String, ?> fields = JSON.readValue(Files.readString(record, StandardCharsets.UTF_8), FIELDS);
        if (!(fields.get("endpoint") instanceof String endpoint)) {
            throw new IllegalStateException("The server record names no endpoint: " + fields);
        }
        return Optional.of(URI.create(endpoint));
    }

    private static void discover(URI endpoint, String token) throws Exception {
        Map<String, ?> meta = Map.of(MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION, MetaKeys.CLIENT_CAPABILITIES, Map.of(), MetaKeys.CLIENT_INFO, Map.of("name", "background-launcher-smoke", "version", "1"));
        String body = JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", McpSchema.METHOD_SERVER_DISCOVER, "params", Map.of("_meta", meta)));
        var request = HttpRequest.newBuilder(endpoint).timeout(START_TIMEOUT).header("Authorization", "Bearer " + token).header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream").header(Headers.MCP_METHOD, McpSchema.METHOD_SERVER_DISCOVER).header(Headers.MCP_PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            require(response.statusCode() == 200, "server/discover over HTTP answered " + response.statusCode() + ": " + response.body());
            Map<String, ?> answer = JSON.readValue(response.body(), FIELDS);
            require(answer.get("result") instanceof Map<?, ?> result && result.get("supportedVersions") instanceof List<?> versions && versions.contains(McpSchema.LATEST_PROTOCOL_VERSION), "server/discover over HTTP did not succeed: " + answer);
        }
    }

    private static String stop(Path work, Path launcher) throws Exception {
        Path captured = work.resolve("stop.txt");
        try (var process = PackagedLauncher.command(work, List.of(launcher.toString(), "stop")).redirectErrorStream(true).redirectOutput(captured.toFile()).start()) {
            require(process.waitFor(STOP_TIMEOUT), "stop did not end in time");
            String output = Files.readString(captured, StandardCharsets.UTF_8);
            require(process.exitValue() == 0, "stop failed: " + output);
            return output;
        }
    }
}
