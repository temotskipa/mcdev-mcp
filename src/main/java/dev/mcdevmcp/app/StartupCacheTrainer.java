package dev.mcdevmcp.app;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.MetaKeys;
import jdk.management.HotSpotAOTCacheMXBean;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.Pipe;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.StructuredTaskScope;

/**
 * The process {@link StartupCache} starts to record an ahead-of-time cache: it runs the real
 * {@code serve} path against in-process pipes, performs the exchange every MCP client opens with,
 * ends the recording and publishes the cache next to its identity.
 */
final class StartupCacheTrainer {
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final McpJsonMapper JSON = McpJsonDefaults.getMapper();
    private static final TypeRef<Map<String, Object>> MESSAGE = new TypeRef<>() {
    };
    private static final List<String> EXCHANGE = List.of(McpSchema.METHOD_SERVER_DISCOVER, McpSchema.METHOD_TOOLS_LIST, McpSchema.METHOD_RESOURCES_LIST);

    private StartupCacheTrainer() {
    }

    static void main(String[] arguments) {
        System.exit(run(Path.of(arguments[0])));
    }

    private static int run(Path cache) {
        try (FileChannel channel = FileChannel.open(StartupCache.lockFile(cache), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock lock = channel.tryLock()) {
            if (lock != null) {
                record(cache);
            }
            return 0;
        } catch (Exception _) {
            return 1;
        }
    }

    private static void record(Path cache) throws Exception {
        String identity = StartupCache.identity(System.getProperty("java.class.path"));
        serveOneSession();
        if (!ManagementFactory.getPlatformMXBean(HotSpotAOTCacheMXBean.class).endRecording()) {
            throw new IllegalStateException("The JVM was not recording an ahead-of-time cache");
        }
        Files.move(StartupCache.recording(cache), cache, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(StartupCache.identityFile(cache), identity, StandardCharsets.UTF_8);
    }

    private static void serveOneSession() throws Exception {
        Pipe requests = Pipe.open();
        Pipe responses = Pipe.open();
        System.setIn(Channels.newInputStream(requests.source()));
        System.setOut(new PrintStream(Channels.newOutputStream(responses.sink()), true, StandardCharsets.UTF_8));
        var discarded = new PrintWriter(OutputStream.nullOutputStream(), false, StandardCharsets.UTF_8);
        try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.<Integer>awaitAllSuccessfulOrThrow(), config -> config.withName("startup-cache").withTimeout(TIMEOUT))) {
            var served = scope.fork(() -> Main.execute(new String[]{"serve"}, Runtime.version().feature(), discarded, discarded));
            scope.fork(() -> converse(requests, responses));
            scope.join();
            if (served.get() != 0) {
                throw new IllegalStateException("The recorded session ended with exit code " + served.get());
            }
        }
    }

    private static String request(int id, String method) throws IOException {
        Map<String, Object> meta = Map.of(MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION, MetaKeys.CLIENT_CAPABILITIES, Map.of(), MetaKeys.CLIENT_INFO, Map.of("name", "startup-cache", "version", "1"));
        return JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", Map.of("_meta", meta)));
    }

    // The server answers requests concurrently, so every answer is awaited before STDIN closes and ends the session.
    private static Integer converse(Pipe requests, Pipe responses) throws IOException {
        try (Writer writer = Channels.newWriter(requests.sink(), StandardCharsets.UTF_8);
             BufferedReader reader = new BufferedReader(new InputStreamReader(Channels.newInputStream(responses.source()), StandardCharsets.UTF_8))) {
            var unanswered = new HashSet<Integer>();
            for (int index = 0; index < EXCHANGE.size(); index++) {
                writer.write(request(index + 1, EXCHANGE.get(index)));
                writer.write('\n');
                unanswered.add(index + 1);
            }
            writer.flush();
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (JSON.readValue(line, MESSAGE).get("id") instanceof Number id) {
                    unanswered.remove(id.intValue());
                }
                if (unanswered.isEmpty()) {
                    return 0;
                }
            }
            throw new IOException("The recorded session closed before answering every request");
        }
    }
}