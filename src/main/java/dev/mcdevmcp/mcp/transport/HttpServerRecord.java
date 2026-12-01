package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * What a running HTTP server leaves in the user's settings directory so that {@code mcdev-mcp stop}, and a
 * second {@code serve --http}, can find it: its process, the time that process started, the packaged launcher
 * that runs it, if any, and the MCP endpoint it serves. The start time tells the server apart from a later
 * process the system gave the same number.
 *
 * @param started  when the server's process started, or {@link Instant#EPOCH} where the system does not say
 * @param launcher the process of the packaged launcher that started the server in a child process and ends
 *                 when it does, as the Windows launcher does
 */
public value record HttpServerRecord(long pid, Instant started, OptionalLong launcher, URI endpoint, String version) {
    private static final String LAUNCHER_PROPERTY = "jpackage.app-path";
    private static final McpJsonMapper JSON = McpJsonDefaults.getMapper();

    public HttpServerRecord {
        Objects.requireNonNull(started, "started");
        Objects.requireNonNull(launcher, "launcher");
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(version, "version");
    }

    /**
     * The record of a server this process runs at {@code endpoint}.
     */
    public static HttpServerRecord ofCurrentProcess(URI endpoint, String version) {
        ProcessHandle self = ProcessHandle.current();
        return new HttpServerRecord(self.pid(), self.info().startInstant().orElse(Instant.EPOCH), packagedLauncher(self), endpoint, version);
    }

    /**
     * A packaged launcher names itself in a system property of the JVM it starts. Where that JVM runs in a
     * child process, the parent is that launcher.
     */
    private static OptionalLong packagedLauncher(ProcessHandle self) {
        String launcherPath = System.getProperty(LAUNCHER_PROPERTY);
        if (launcherPath == null) {
            return OptionalLong.empty();
        }
        return self.parent().filter(parent -> parent.info().command().map(command -> samePath(command, launcherPath)).orElse(false)).map(parent -> OptionalLong.of(parent.pid())).orElseGet(OptionalLong::empty);
    }

    private static boolean samePath(String first, String second) {
        try {
            return Path.of(first).equals(Path.of(second));
        } catch (InvalidPathException _) {
            return false;
        }
    }

    /**
     * Reads the record; empty when there is none. A file that holds no record is reported rather than taken
     * for an absent server, since the server it described may still be running.
     */
    public static Optional<HttpServerRecord> read(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        if (Files.notExists(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(JSON.readValue(Files.readString(file, StandardCharsets.UTF_8), HttpServerRecord.class));
        } catch (IOException | RuntimeException failure) {
            // The mapper reports a malformed document or a missing field as an unchecked exception.
            throw new IOException("The HTTP server record " + file + " is unreadable; delete it once no mcdev-mcp server is running", failure);
        }
    }

    /**
     * The record of the server that is running, if one is. A record that cannot be read describes no server
     * anyone could reach or stop.
     */
    public static Optional<HttpServerRecord> running(Path file) {
        try {
            return read(file).filter(record -> record.process().isPresent());
        } catch (IOException _) {
            return Optional.empty();
        }
    }

    /**
     * Publishes the record whole: a reader sees the previous file or this one.
     */
    public void write(Path file) throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path staged = Files.createTempFile(directory, "http-server", ".tmp");
        try {
            Files.writeString(staged, JSON.writeValueAsString(this), StandardCharsets.UTF_8);
            Files.move(staged, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    /**
     * The server's process while it runs.
     */
    public Optional<ProcessHandle> process() {
        return ProcessHandle.of(pid).filter(ProcessHandle::isAlive).filter(process -> started.equals(Instant.EPOCH) || process.info().startInstant().map(started::equals).orElse(true));
    }

    /**
     * Every process that holds the server's files open while it runs: the server and, where one runs it,
     * its packaged launcher. Empty once the server has ended.
     */
    public List<ProcessHandle> processes() {
        return process().map(server -> {
            Optional<ProcessHandle> parent = launcher.isPresent() ? server.parent().filter(process -> process.pid() == launcher.getAsLong()) : Optional.empty();
            return parent.map(process -> List.of(server, process)).orElseGet(() -> List.of(server));
        }).orElseGet(List::of);
    }

    /**
     * Removes the file if it still holds this record; a server started after this one owns it otherwise.
     * Best effort: a record left behind names a process that has ended, which readers take for no server.
     */
    public void deleteIfCurrent(Path file) {
        try {
            if (read(file).filter(this::equals).isPresent()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException _) {
            // See above: a stale record is harmless.
        }
    }
}
