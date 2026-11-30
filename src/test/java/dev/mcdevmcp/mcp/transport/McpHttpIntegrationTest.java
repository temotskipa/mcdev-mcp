package dev.mcdevmcp.mcp.transport;

import dev.mcdevmcp.mcp.ServerDefinition;
import dev.mcdevmcp.mcp.resource.ResourceCatalog;
import dev.mcdevmcp.mcp.tool.CompleteToolBindings;
import dev.mcdevmcp.mcp.tool.ToolCatalog;
import dev.mcdevmcp.mcp.tool.ToolDeclarations;
import dev.mcdevmcp.mcp.tool.api.ToolBinding;
import dev.mcdevmcp.mcp.tool.api.ToolHandlers;
import dev.mcdevmcp.mcp.tool.api.ToolInput;
import dev.mcdevmcp.mcp.tool.api.ToolResult;
import dev.mcdevmcp.storage.ConfigPaths;
import dev.mcdevmcp.support.AppEnvironment;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.modern.McpHttp.Headers;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.ErrorCodes;
import io.modelcontextprotocol.modern.McpSchema.MetaKeys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class McpHttpIntegrationTest {
    private static final Path JAR = Path.of(System.getProperty("mcdevMcpJar"));
    private static final Path JAVA = Path.of(System.getProperty("mcdevMcpJava"));
    private static final McpJsonMapper MAPPER = McpJsonDefaults.getMapper();
    private static final TypeRef<Map<String, Object>> MAP_TYPE = new TypeRef<>() {
    };
    private static final TypeRef<List<Map<String, Object>>> LIST_OF_MAPS_TYPE = new TypeRef<>() {
    };
    private static final String TOKEN = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final Pattern ENDPOINT_LINE = Pattern.compile("serving MCP at (http://127\\.0\\.0\\.1:\\d+/mcp)");

    @TempDir
    Path temporaryDirectory;

    private HttpClient client;
    private LocalHttpServer server;

    private static Map<String, Object> meta(String clientName) {
        return Map.of(MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION, MetaKeys.CLIENT_CAPABILITIES, Map.of(), MetaKeys.CLIENT_INFO, Map.of("name", clientName, "version", "1"));
    }

    private static Map<String, Object> request(int id, String method, Map<String, Object> params, String clientName) {
        var withMeta = new LinkedHashMap<>(params);
        withMeta.put("_meta", meta(clientName));
        return Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", withMeta);
    }

    /**
     * The headers a 2026-07-28 client sends with a request, which the transport checks against its body.
     */
    private static HttpRequest.Builder mcpRequest(URI endpoint, Map<String, Object> body) throws IOException {
        var builder = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream").POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)));
        String method = (String) body.get("method");
        builder.header(Headers.MCP_METHOD, method);
        Map<String, Object> params = MAPPER.convertValue(body.get("params"), MAP_TYPE);
        if (params.get("_meta") instanceof Map<?, ?> meta && meta.get(MetaKeys.PROTOCOL_VERSION) instanceof String version) {
            builder.header(Headers.MCP_PROTOCOL_VERSION, version);
        }
        if (method.equals("tools/call") && params.get("name") instanceof String name) {
            builder.header(Headers.MCP_NAME, name);
        }
        return builder;
    }

    private static Map<String, Object> json(HttpResponse<String> response) throws IOException {
        return MAPPER.readValue(response.body(), MAP_TYPE);
    }

    private static Map<String, Object> result(HttpResponse<String> response) throws IOException {
        assertEquals(200, response.statusCode(), response::body);
        var body = json(response);
        assertFalse(body.containsKey("error"), () -> "expected a result: " + body);
        return MAPPER.convertValue(body.get("result"), MAP_TYPE);
    }

    private static ServerDefinition definition() {
        ToolInput<?> snapshotInput = ToolDeclarations.all().stream().filter(declaration -> declaration.name().equals("mc_snapshot")).findFirst().orElseThrow().input();
        var snapshot = ToolBinding.content(snapshotInput, (_, _) -> ToolHandlers.completed(ToolResult.text("snapshot over http")));
        var catalog = ToolCatalog.load(new AppEnvironment(Map.of()), CompleteToolBindings.including(MAPPER, Map.of("mc_snapshot", snapshot)), MAPPER);
        return new ServerDefinition("mcdev-mcp", "test", ResourceCatalog.INSTRUCTIONS, catalog, new ResourceCatalog());
    }

    /**
     * Sends a request with a {@code Host} header of the test's choosing, which the JDK client will not send.
     */
    private static String statusLineWithHost(URI endpoint, String host) throws IOException {
        String body = MAPPER.writeValueAsString(request(1, "server/discover", Map.of(), "rebinding"));
        String request = "POST " + endpoint.getPath() + " HTTP/1.1\r\nHost: " + host + "\r\nAuthorization: Bearer " + TOKEN + "\r\nContent-Type: application/json\r\nMcp-Method: server/discover\r\nMCP-Protocol-Version: " + McpSchema.LATEST_PROTOCOL_VERSION + "\r\nContent-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n\r\n" + body;
        try (var socket = new Socket(InetAddress.getLoopbackAddress(), endpoint.getPort())) {
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
            var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            return reader.readLine();
        }
    }

    @BeforeEach
    void start() throws IOException {
        client = HttpClient.newHttpClient();
        server = McpSdkAdapter.startHttp(MAPPER, 0, AccessToken.of(TOKEN), definition(), Executors.newVirtualThreadPerTaskExecutor(), () -> {
        });
    }

    @AfterEach
    void stop() {
        server.close();
        client.close();
    }

    @Test
    void servesSeveralClientsFromOneServer() throws Exception {
        URI endpoint = server.endpoint();
        assertEquals("127.0.0.1", endpoint.getHost());
        assertEquals("/mcp", endpoint.getPath());

        try (var other = HttpClient.newHttpClient()) {
            var discover = result(client.send(mcpRequest(endpoint, request(1, "server/discover", Map.of(), "first")).header("Authorization", "Bearer " + TOKEN).build(), HttpResponse.BodyHandlers.ofString()));
            assertEquals(List.of(McpSchema.LATEST_PROTOCOL_VERSION), discover.get("supportedVersions"));
            assertEquals(Map.of("name", "mcdev-mcp", "version", "test"), MAPPER.convertValue(discover.get("_meta"), MAP_TYPE).get(MetaKeys.SERVER_INFO));

            var tools = result(other.send(mcpRequest(endpoint, request(1, "tools/list", Map.of(), "second")).header("Authorization", "bearer " + TOKEN).build(), HttpResponse.BodyHandlers.ofString()));
            var names = MAPPER.convertValue(tools.get("tools"), LIST_OF_MAPS_TYPE).stream().map(tool -> tool.get("name")).toList();
            assertTrue(names.contains("mc_snapshot"), names::toString);

            var call = result(other.send(mcpRequest(endpoint, request(2, "tools/call", Map.of("name", "mc_snapshot", "arguments", Map.of()), "second")).header("Authorization", "Bearer " + TOKEN).build(), HttpResponse.BodyHandlers.ofString()));
            var content = MAPPER.convertValue(call.get("content"), LIST_OF_MAPS_TYPE);
            assertEquals("snapshot over http", content.getFirst().get("text"));
        }
    }

    @Test
    void refusesRequestsWithoutTheAccessToken() throws Exception {
        URI endpoint = server.endpoint();
        Map<String, Object> discover = request(1, "server/discover", Map.of(), "intruder");

        var missing = client.send(mcpRequest(endpoint, discover).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, missing.statusCode());
        assertEquals(Optional.of("Bearer realm=\"mcdev-mcp\""), missing.headers().firstValue("WWW-Authenticate"));

        var wrong = client.send(mcpRequest(endpoint, discover).header("Authorization", "Bearer " + TOKEN.replace('A', 'B')).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, wrong.statusCode());

        var otherScheme = client.send(mcpRequest(endpoint, discover).header("Authorization", "Basic " + TOKEN).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, otherScheme.statusCode());

        var repeated = client.send(mcpRequest(endpoint, discover).header("Authorization", "Bearer " + TOKEN).header("Authorization", "Bearer " + TOKEN).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, repeated.statusCode());

        var get = client.send(HttpRequest.newBuilder(endpoint).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, get.statusCode());
    }

    @Test
    void refusesWebPagesAndForeignHostNames() throws Exception {
        URI endpoint = server.endpoint();
        var fromPage = client.send(mcpRequest(endpoint, request(1, "server/discover", Map.of(), "page")).header("Authorization", "Bearer " + TOKEN).header("Origin", "https://attacker.example").build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, fromPage.statusCode());

        assertTrue(statusLineWithHost(endpoint, "attacker.example:" + endpoint.getPort()).startsWith("HTTP/1.1 421 "));
        assertTrue(statusLineWithHost(endpoint, "localhost:" + endpoint.getPort()).startsWith("HTTP/1.1 200 "));
    }

    @Test
    void answersTheLegacyHandshakeAndOtherVerbsAsTheProtocolRequires() throws Exception {
        URI endpoint = server.endpoint();
        Map<String, Object> initialize = Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(), "clientInfo", Map.of("name", "legacy", "version", "1")));
        var legacy = client.send(HttpRequest.newBuilder(endpoint).header("Content-Type", "application/json").header("Authorization", "Bearer " + TOKEN).POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(initialize))).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(400, legacy.statusCode());
        var error = MAPPER.convertValue(json(legacy).get("error"), MAP_TYPE);
        assertEquals(ErrorCodes.UNSUPPORTED_PROTOCOL_VERSION, error.get("code"));

        var get = client.send(HttpRequest.newBuilder(endpoint).header("Authorization", "Bearer " + TOKEN).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(405, get.statusCode());

        var elsewhere = client.send(HttpRequest.newBuilder(endpoint.resolve("/other")).header("Authorization", "Bearer " + TOKEN).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(404, elsewhere.statusCode());
    }

    @Test
    void reportsAPortThatAnotherServerHolds() {
        int port = server.endpoint().getPort();
        var failure = assertThrows(IOException.class, () -> McpSdkAdapter.startHttp(MAPPER, port, AccessToken.of(TOKEN), definition(), Executors.newVirtualThreadPerTaskExecutor(), () -> {
        }));
        assertTrue(failure.getMessage().contains("Port " + port + " on 127.0.0.1 is already in use"), failure::getMessage);
    }

    @Test
    void shadedJarServesHttpWithTheTokenFromTheUsersSettings() throws Exception {
        Map<String, String> environment = Map.of("LOCALAPPDATA", temporaryDirectory.toString(), "XDG_CACHE_HOME", temporaryDirectory.toString(), "XDG_CONFIG_HOME", temporaryDirectory.toString());
        var processBuilder = new ProcessBuilder(JAVA.toString(), "--enable-preview", "-Duser.home=" + temporaryDirectory, "-jar", JAR.toString(), "serve", "--http", "--port", "0");
        processBuilder.environment().putAll(environment);
        processBuilder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        try (var process = processBuilder.start()) {
            try {
                assertServesHttp(process, environment);
            } finally {
                // Closing a process waits for it to end, and a serving process only ends when it is stopped.
                process.destroy();
                if (!process.waitFor(Duration.ofSeconds(10))) {
                    process.destroyForcibly();
                }
            }
        }
    }

    private void assertServesHttp(Process process, Map<String, String> environment) throws Exception {
        try (var errors = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            Matcher matcher = null;
            for (String line = errors.readLine(); line != null && matcher == null; line = errors.readLine()) {
                Matcher candidate = ENDPOINT_LINE.matcher(line);
                matcher = candidate.find() ? candidate : null;
            }
            assertNotNull(matcher, "the server exited before it started serving");
            URI endpoint = URI.create(matcher.group(1));

            Path tokenFile = ConfigPaths.forEnvironment(System.getProperty("os.name"), environment, temporaryDirectory).httpToken();
            String token = Files.readString(tokenFile, StandardCharsets.US_ASCII).strip();
            var discover = result(client.send(mcpRequest(endpoint, request(1, "server/discover", Map.of(), "jar")).header("Authorization", "Bearer " + token).build(), HttpResponse.BodyHandlers.ofString()));
            assertEquals(Map.of("name", "mcdev-mcp", "version", System.getProperty("mcdevMcpVersion")), MAPPER.convertValue(discover.get("_meta"), MAP_TYPE).get(MetaKeys.SERVER_INFO));
            var tools = result(client.send(mcpRequest(endpoint, request(2, "tools/list", Map.of(), "jar")).header("Authorization", "Bearer " + token).build(), HttpResponse.BodyHandlers.ofString()));
            assertFalse(MAPPER.convertValue(tools.get("tools"), LIST_OF_MAPS_TYPE).isEmpty());
        }
    }
}
