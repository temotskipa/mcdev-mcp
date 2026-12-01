package dev.mcdevmcp.mcp.transport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

class HttpServerRecordTest {
    private static final Path JAVA = Path.of(System.getProperty("mcdevMcpJava"));
    private static final URI ENDPOINT = URI.create("http://127.0.0.1:47320/mcp");

    @TempDir
    Path temporaryDirectory;

    private static ProcessHandle endedProcess() throws Exception {
        try (var process = new ProcessBuilder(JAVA.toString(), "-version").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()) {
            assertTrue(process.waitFor(Duration.ofSeconds(30)), "java -version did not end");
            return process.toHandle();
        }
    }

    @Test
    void namesTheRunningServerThroughItsFile() throws IOException {
        Path file = temporaryDirectory.resolve("settings").resolve("http-server.json");
        var record = HttpServerRecord.ofCurrentProcess(ENDPOINT, "3.0.0");

        record.write(file);

        assertEquals(Optional.of(record), HttpServerRecord.read(file));
        assertEquals(Optional.of(record), HttpServerRecord.running(file));
        assertEquals(List.of(ProcessHandle.current()), record.processes());
        assertEquals(OptionalLong.empty(), record.launcher(), "a test JVM is not started by a packaged launcher");
    }

    @Test
    void keepsTheLauncherOfAPackagedServer() throws IOException {
        Path file = temporaryDirectory.resolve("http-server.json");
        var record = new HttpServerRecord(4242, Instant.parse("2026-12-01T18:41:29.123456700Z"), OptionalLong.of(4241), ENDPOINT, "3.0.0");

        record.write(file);

        assertEquals(Optional.of(record), HttpServerRecord.read(file));
    }

    @Test
    void anEndedProcessOrAReusedNumberIsNoServer() throws Exception {
        Path file = temporaryDirectory.resolve("http-server.json");
        ProcessHandle ended = endedProcess();
        var endedServer = new HttpServerRecord(ended.pid(), ended.info().startInstant().orElse(Instant.EPOCH), OptionalLong.empty(), ENDPOINT, "3.0.0");
        var reused = new HttpServerRecord(ProcessHandle.current().pid(), Instant.parse("2001-01-01T00:00:00Z"), OptionalLong.empty(), ENDPOINT, "3.0.0");

        endedServer.write(file);
        assertEquals(Optional.of(endedServer), HttpServerRecord.read(file));
        assertEquals(Optional.empty(), HttpServerRecord.running(file));
        assertEquals(List.of(), endedServer.processes());

        reused.write(file);
        assertEquals(Optional.empty(), HttpServerRecord.running(file));
        assertEquals(Optional.empty(), reused.process());
    }

    @Test
    void reportsAFileThatHoldsNoRecord() throws IOException {
        Path file = temporaryDirectory.resolve("http-server.json");
        assertEquals(Optional.empty(), HttpServerRecord.read(file));

        Files.writeString(file, "{\"pid\":", StandardCharsets.UTF_8);
        var malformed = assertThrows(IOException.class, () -> HttpServerRecord.read(file));
        assertTrue(malformed.getMessage().contains("is unreadable"), malformed::getMessage);
        assertEquals(Optional.empty(), HttpServerRecord.running(file));

        Files.writeString(file, "{\"pid\":1}", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> HttpServerRecord.read(file));
    }

    @Test
    void leavesTheRecordOfALaterServerInPlace() throws IOException {
        Path file = temporaryDirectory.resolve("http-server.json");
        var earlier = new HttpServerRecord(1, Instant.parse("2026-12-01T10:00:00Z"), OptionalLong.empty(), ENDPOINT, "3.0.0");
        var later = HttpServerRecord.ofCurrentProcess(ENDPOINT, "3.0.0");

        later.write(file);
        earlier.deleteIfCurrent(file);
        assertTrue(Files.exists(file));

        later.deleteIfCurrent(file);
        assertFalse(Files.exists(file));
    }
}
