package dev.mcdevmcp.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * The HTTP server's own account of when it served and why it stopped or could not start. A server started at
 * logon has no console, so this file is the only place its messages reach. Each line names the time and the
 * process; once the file outgrows {@link #LIMIT} it is set aside and a new one begins.
 */
value class HttpServerLog {
    private static final long LIMIT = 1L << 20;

    private final Path file;

    HttpServerLog(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    /**
     * Best effort: the log never decides whether the server runs.
     */
    void write(String message) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            if (Files.isRegularFile(file) && Files.size(file) > LIMIT) {
                Files.move(file, file.resolveSibling(file.getFileName() + ".1"), StandardCopyOption.REPLACE_EXISTING);
            }
            String line = Instant.now().truncatedTo(ChronoUnit.SECONDS) + " [" + ProcessHandle.current().pid() + "] " + message + System.lineSeparator();
            Files.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException _) {
            // See above.
        }
    }
}
