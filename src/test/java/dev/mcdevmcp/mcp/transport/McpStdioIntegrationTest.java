package dev.mcdevmcp.mcp.transport;

import dev.mcdevmcp.mcp.McpContractTestSupport;
import dev.mcdevmcp.mcp.ServerDefinition;
import dev.mcdevmcp.mcp.resource.ResourceCatalog;
import dev.mcdevmcp.mcp.tool.*;
import dev.mcdevmcp.mcp.tool.api.*;
import dev.mcdevmcp.support.AppEnvironment;
import dev.mcdevmcp.support.AppVersion;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.ErrorCodes;
import io.modelcontextprotocol.modern.McpSchema.MetaKeys;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URI;
import java.nio.channels.Channels;
import java.nio.channels.Pipe;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class McpStdioIntegrationTest {
    private static final Path JAR = Path.of(System.getProperty("mcdevMcpJar"));
    private static final Path JAVA = Path.of(System.getProperty("mcdevMcpJava"));
    private static final McpJsonMapper MAPPER = McpJsonDefaults.getMapper();
    private static final TypeRef<Map<String, Object>> MAP_TYPE = new TypeRef<>() {
    };
    private static final TypeRef<List<Map<String, Object>>> LIST_OF_MAPS_TYPE = new TypeRef<>() {
    };
    private static final Map<String, Object> META = Map.of(MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION, MetaKeys.CLIENT_CAPABILITIES, Map.of(), MetaKeys.CLIENT_INFO, Map.of("name", "contract-test", "version", "1"));

    @TempDir
    Path temporaryDirectory;

    private static <T> T await(Mono<T> mono) throws Exception {
        T value = mono.toFuture().get(5, TimeUnit.SECONDS);
        assertNotNull(value, "the Mono completed without a value");
        return value;
    }

    private static Map<String, Object> map(Object value) {
        return MAPPER.convertValue(value, MAP_TYPE);
    }

    private static Map<String, Object> result(Map<String, Object> response) {
        assertFalse(response.containsKey("error"), () -> "expected a result: " + response);
        return map(response.get("result"));
    }

    private static Map<String, Object> error(Map<String, Object> response) {
        assertFalse(response.containsKey("result"), () -> "expected an error: " + response);
        return map(response.get("error"));
    }

    private static Map<String, Object> contractResult(String contractName) throws IOException {
        return map(McpContractTestSupport.readContract(contractName).get("result"));
    }

    private static void assertModernResult(Map<String, Object> result) {
        assertEquals("complete", result.get("resultType"));
        assertEquals(Map.of("name", "mcdev-mcp", "version", System.getProperty("mcdevMcpVersion")), map(result.get("_meta")).get(MetaKeys.SERVER_INFO));
    }

    private static void assertUncachedList(Map<String, Object> result) {
        assertModernResult(result);
        assertEquals(0, result.get("ttlMs"));
        assertEquals("private", result.get("cacheScope"));
        assertFalse(result.containsKey("nextCursor"));
    }

    private static void assertError(Map<String, Object> response, int code, String message) {
        var error = error(response);
        assertEquals(code, error.get("code"));
        assertEquals(message, error.get("message"));
    }

    private static Map<String, Object> readJsonLine(BufferedReader reader) throws IOException {
        String line = reader.readLine();
        assertNotNull(line, "server closed STDOUT before responding");
        return MAPPER.readValue(line, MAP_TYPE);
    }

    private static void write(Writer writer, Map<String, Object> message) throws IOException {
        writer.write(MAPPER.writeValueAsString(message) + "\n");
        writer.flush();
    }

    private static Map<String, Object> request(int id, String method, Map<String, Object> params) {
        var withMeta = new LinkedHashMap<>(params);
        withMeta.put("_meta", META);
        return requestWithoutMeta(id, method, withMeta);
    }

    private static Map<String, Object> requestWithoutMeta(int id, String method, Map<String, Object> params) {
        var request = new LinkedHashMap<String, Object>();
        request.put("jsonrpc", "2.0");
        request.put("id", id);
        request.put("method", method);
        request.put("params", params);
        return request;
    }

    private static ToolBinding<TestEmptyArguments> binding(ToolHandler<TestEmptyArguments> handler) {
        return ToolBinding.content(ToolInput.of(TestEmptyArguments.class, RecordInputSchemaFactory.standard()), handler);
    }

    private static ToolInput<?> snapshotInput() {
        return ToolDeclarations.all().stream().filter(declaration -> declaration.name().equals("mc_snapshot")).findFirst().orElseThrow().input();
    }

    @Test
    void shadedJarServesOnlyJsonRpcOverStdio() throws Exception {
        var processBuilder = new ProcessBuilder(JAVA.toString(), "--enable-preview", "-Duser.home=" + temporaryDirectory, "-jar", JAR.toString(), "serve");
        processBuilder.environment().put("LOCALAPPDATA", temporaryDirectory.toString());
        processBuilder.environment().put("XDG_CACHE_HOME", temporaryDirectory.toString());
        var process = processBuilder.start();
        try {
            var writer = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
            try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                try {
                    write(writer, request(1, "server/discover", Map.of()));
                    var discover = readJsonLine(reader);
                    write(writer, request(2, "tools/list", Map.of()));
                    var tools = readJsonLine(reader);
                    write(writer, request(3, "resources/list", Map.of()));
                    var resources = readJsonLine(reader);
                    write(writer, request(4, "resources/read", Map.of("uri", "mcdev://guides/python-scripting")));
                    var resource = readJsonLine(reader);
                    write(writer, request(5, "tools/call", Map.of("name", "not_a_tool")));
                    var unknownTool = readJsonLine(reader);
                    write(writer, request(6, "tools/call", Map.of("name", "mc_version", "arguments", Map.of("action", "list"))));
                    var versionList = readJsonLine(reader);
                    write(writer, request(7, "tools/call", Map.of("name", "mc_record_video", "arguments", Map.of("frames", 1, "interval", Map.of("kind", "fixed", "intervalSeconds", 0.05)))));
                    var taggedInterval = readJsonLine(reader);
                    write(writer, request(8, "mcdev/unknown", Map.of()));
                    var unknownMethod = readJsonLine(reader);
                    write(writer, request(9, "resources/read", Map.of("uri", "mcdev://guides/not-present")));
                    var unknownResource = readJsonLine(reader);
                    write(writer, request(10, "resources/read", Map.of()));
                    var missingResourceUri = readJsonLine(reader);
                    write(writer, request(11, "resources/read", Map.of("uri", "")));
                    var emptyResourceUri = readJsonLine(reader);
                    write(writer, request(12, "tools/call", Map.of("name", "mc_version", "arguments", Map.of("action", "nope"))));
                    var invalidArguments = readJsonLine(reader);
                    write(writer, requestWithoutMeta(13, "initialize", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(), "clientInfo", Map.of("name", "legacy-client", "version", "1"))));
                    var legacyInitialize = readJsonLine(reader);
                    write(writer, requestWithoutMeta(14, "tools/list", Map.of()));
                    var withoutMeta = readJsonLine(reader);

                    var discoverResult = result(discover);
                    var expectedDiscover = contractResult("server-discover.json");
                    expectedDiscover.put("_meta", Map.of(MetaKeys.SERVER_INFO, Map.of("name", "mcdev-mcp", "version", System.getProperty("mcdevMcpVersion"))));
                    assertEquals(McpContractTestSupport.normalize(expectedDiscover), McpContractTestSupport.normalize(discoverResult));
                    assertEquals(ResourceCatalog.INSTRUCTIONS, discoverResult.get("instructions"));

                    var toolsResult = result(tools);
                    assertUncachedList(toolsResult);
                    assertEquals(McpContractTestSupport.normalize(contractResult("tools-list-default.json").get("tools")), McpContractTestSupport.normalize(toolsResult.get("tools")));

                    var resourcesResult = result(resources);
                    assertUncachedList(resourcesResult);
                    assertEquals(McpContractTestSupport.normalize(contractResult("resources-list.json").get("resources")), McpContractTestSupport.normalize(resourcesResult.get("resources")));

                    var resourceResult = result(resource);
                    assertModernResult(resourceResult);
                    var resourceContents = MAPPER.convertValue(resourceResult.get("contents"), LIST_OF_MAPS_TYPE);
                    assertEquals(1, resourceContents.size());
                    assertEquals("mcdev://guides/python-scripting", resourceContents.getFirst().get("uri"));
                    assertEquals("text/markdown", resourceContents.getFirst().get("mimeType"));
                    assertEquals(new ResourceCatalog().read(URI.create("mcdev://guides/python-scripting")).text(), resourceContents.getFirst().get("text"));

                    var versionResult = result(versionList);
                    assertModernResult(versionResult);
                    var versionContent = MAPPER.convertValue(versionResult.get("content"), LIST_OF_MAPS_TYPE);
                    String executableJar = AppVersion.executableJarName();
                    assertEquals("No Minecraft versions found.\n\nRun this command to initialize a version:\n  java --enable-preview -jar " + executableJar + " init -v <version>\n\nExample:\n  java --enable-preview -jar " + executableJar + " init -v 1.21.11", versionContent.getFirst().get("text"));
                    assertNotEquals(Boolean.TRUE, versionResult.get("isError"));

                    assertTrue(taggedInterval.containsKey("result") || taggedInterval.containsKey("error"), "tagged interval request must receive a JSON-RPC response");
                    if (taggedInterval.containsKey("result")) {
                        assertFalse(taggedInterval.containsKey("error"), "tagged intervals must reach the tool handler");
                    }

                    assertError(unknownTool, ErrorCodes.INVALID_PARAMS, "Unknown tool: not_a_tool");
                    assertError(unknownMethod, ErrorCodes.METHOD_NOT_FOUND, "Method not found: mcdev/unknown");
                    assertError(unknownResource, ErrorCodes.INVALID_PARAMS, "Unknown resource: mcdev://guides/not-present");
                    assertEquals(Map.of("uri", "mcdev://guides/not-present"), error(unknownResource).get("data"));
                    assertError(missingResourceUri, ErrorCodes.INVALID_PARAMS, "Malformed ReadResourceRequest");
                    assertError(emptyResourceUri, ErrorCodes.INVALID_PARAMS, "Unknown resource: ");

                    var invalidResult = result(invalidArguments);
                    assertEquals(true, invalidResult.get("isError"));
                    assertTrue(String.valueOf(MAPPER.convertValue(invalidResult.get("content"), LIST_OF_MAPS_TYPE).getFirst().get("text")).startsWith("Invalid arguments: "));

                    var legacyError = error(legacyInitialize);
                    assertEquals(ErrorCodes.UNSUPPORTED_PROTOCOL_VERSION, legacyError.get("code"));
                    assertEquals(Map.of("supported", List.of(McpSchema.LATEST_PROTOCOL_VERSION), "requested", "2025-11-25"), legacyError.get("data"));
                    assertError(withoutMeta, ErrorCodes.INVALID_PARAMS, "params._meta is required");
                } finally {
                    writer.close();
                }

                assertTrue(process.waitFor(Duration.ofSeconds(15)), "shaded JAR did not stop after STDIN closed");
                assertEquals("", reader.lines().collect(Collectors.joining("\n")), "serve emitted trailing data on STDOUT");
            }

            assertEquals(0, process.exitValue());
            assertArrayEquals(new byte[0], process.getErrorStream().readAllBytes(), "serve emitted diagnostics to STDERR");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(Duration.ofSeconds(5));
            }
        }
    }

    @Test
    void cancellationNotificationCancelsTheRunningHandlerAndLeavesTheServerAnswering() throws Exception {
        var entered = new CompletableFuture<ToolCancellation>();
        var pending = new CompletableFuture<ContentToolResult<Void>>();
        var slow = ToolBinding.content(snapshotInput(), (_, signal) -> {
            entered.complete(signal);
            return pending;
        });
        var catalog = ToolCatalog.load(new AppEnvironment(Map.of()), CompleteToolBindings.including(MAPPER, Map.of("mc_snapshot", slow)), MAPPER);
        var definition = new ServerDefinition("mcdev-mcp", "test", ResourceCatalog.INSTRUCTIONS, catalog, new ResourceCatalog());
        Pipe requests = Pipe.open();
        Pipe responses = Pipe.open();

        try (var server = McpSdkAdapter.startStdio(MAPPER, Channels.newInputStream(requests.source()), Channels.newOutputStream(responses.sink()), definition, Executors.newVirtualThreadPerTaskExecutor(), () -> {
        });
             var writer = Channels.newWriter(requests.sink(), StandardCharsets.UTF_8);
             var reader = new BufferedReader(new InputStreamReader(Channels.newInputStream(responses.source()), StandardCharsets.UTF_8))) {
            write(writer, request(1, "tools/call", Map.of("name", "mc_snapshot", "arguments", Map.of())));
            ToolCancellation signal = entered.get(5, TimeUnit.SECONDS);
            write(writer, Map.of("jsonrpc", "2.0", "method", "notifications/cancelled", "params", Map.of("requestId", 1, "reason", "test")));

            var cancelled = new CompletableFuture<Void>();
            pending.whenComplete((_, _) -> cancelled.complete(null));
            cancelled.get(5, TimeUnit.SECONDS);
            assertTrue(pending.isCancelled());
            assertTrue(signal.isCancelled());

            write(writer, request(2, "server/discover", Map.of()));
            var next = readJsonLine(reader);
            assertEquals(2, next.get("id"), "a cancelled request must not be answered");
            assertEquals(Map.of("name", "mcdev-mcp", "version", "test"), map(result(next).get("_meta")).get(MetaKeys.SERVER_INFO));

            requests.sink().close();
            server.awaitInputClosed();
        }
    }

    @Test
    void incompleteHandlerDoesNotBlockAnotherRequestAndCancellationCancelsItsFuture() throws Exception {
        var pending = new CompletableFuture<ContentToolResult<Void>>();
        AtomicReference<ToolCancellation> cancellation = new AtomicReference<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var adapter = new McpSdkAdapter(MAPPER, executor);
            var slow = new ToolDefinition("slow", "slow", binding((_, signal) -> {
                cancellation.set(signal);
                return pending;
            }), ToolAvailability.ALWAYS);
            var fast = new ToolDefinition("fast", "fast", binding((_, _) -> ToolHandlers.completed(ToolResult.text("fast"))), ToolAvailability.ALWAYS);

            var slowRequest = McpSchema.CallToolRequest.builder("slow").arguments(Map.of()).build();
            var fastRequest = McpSchema.CallToolRequest.builder("fast").arguments(Map.of()).build();
            var slowSubscription = adapter.call(slow, slowRequest).subscribe();
            var fastResult = await(adapter.call(fast, fastRequest));

            assertEquals("fast", assertInstanceOf(McpSchema.TextContent.class, fastResult.content().getFirst()).text());
            slowSubscription.dispose();
            assertTrue(pending.isCancelled());
            assertTrue(cancellation.get().isCancelled());
        }
    }

    @Test
    void synchronousAndAsynchronousHandlerFailuresBecomeToolErrors() throws Exception {
        var synchronous = new ToolDefinition("sync", "sync", binding((_, _) -> {
            throw new IllegalStateException("sync failure");
        }), ToolAvailability.ALWAYS);
        var asynchronous = new ToolDefinition("async", "async", binding((_, _) -> CompletableFuture.failedFuture(new IllegalStateException("async failure"))), ToolAvailability.ALWAYS);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var adapter = new McpSdkAdapter(MAPPER, executor);

            var syncResult = await(adapter.call(synchronous, McpSchema.CallToolRequest.builder("sync").arguments(Map.of()).build()));
            var asyncResult = await(adapter.call(asynchronous, McpSchema.CallToolRequest.builder("async").arguments(Map.of()).build()));

            assertTrue(syncResult.isError());
            assertEquals("Error executing sync: sync failure", assertInstanceOf(McpSchema.TextContent.class, syncResult.content().getFirst()).text());
            assertTrue(asyncResult.isError());
            assertEquals("Error executing async: async failure", assertInstanceOf(McpSchema.TextContent.class, asyncResult.content().getFirst()).text());
        }
    }
}
