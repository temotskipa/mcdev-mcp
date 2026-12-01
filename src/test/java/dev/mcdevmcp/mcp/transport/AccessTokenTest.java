package dev.mcdevmcp.mcp.transport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AccessTokenTest {
    private static final String VALUE = "0123456789abcdefghijABCDEFGHIJ-_0123456789x";

    @TempDir
    Path temporaryDirectory;

    @Test
    void createsARandomTokenOnceAndReusesIt() throws IOException {
        Path file = temporaryDirectory.resolve("settings").resolve("http-token");

        AccessToken first = AccessToken.loadOrCreate(file);
        String stored = Files.readString(file, StandardCharsets.US_ASCII).strip();
        assertTrue(stored.matches("[A-Za-z0-9_-]{43}"), stored);
        assertTrue(first.authorizes(List.of("Bearer " + stored)));

        AccessToken second = AccessToken.loadOrCreate(file);
        assertTrue(second.authorizes(List.of("Bearer " + stored)));
        assertEquals(stored, Files.readString(file, StandardCharsets.US_ASCII).strip());
        try (var left = Files.list(file.getParent())) {
            assertEquals(List.of(file), left.toList(), "the staged file must not be left behind");
        }
    }

    @Test
    void readsATokenWithoutCreatingOne() throws IOException {
        Path file = temporaryDirectory.resolve("http-token");

        assertEquals(Optional.empty(), AccessToken.read(file));
        assertFalse(Files.exists(file));

        Files.writeString(file, VALUE + System.lineSeparator(), StandardCharsets.US_ASCII);
        assertTrue(AccessToken.read(file).orElseThrow().authorizes(List.of(AccessToken.of(VALUE).authorization())));
    }

    @Test
    void keepsTheTokenFromOtherAccounts() throws IOException {
        Path file = temporaryDirectory.resolve("http-token");
        assumeTrue(file.getFileSystem().supportedFileAttributeViews().contains("posix"));

        AccessToken.loadOrCreate(file);

        assertEquals(Set.copyOf(PosixFilePermissions.fromString("rw-------")), Files.getPosixFilePermissions(file));
    }

    @Test
    void reportsAMalformedFileInsteadOfReplacingIt() throws IOException {
        Path file = temporaryDirectory.resolve("http-token");
        Files.writeString(file, "not a token");

        var failure = assertThrows(IOException.class, () -> AccessToken.loadOrCreate(file));

        assertTrue(failure.getMessage().contains("delete the file"), failure::getMessage);
        assertEquals("not a token", Files.readString(file));
    }

    @Test
    void authorizesOnlyOneBearerLineWithTheToken() {
        AccessToken token = AccessToken.of(VALUE);

        assertTrue(token.authorizes(List.of("Bearer " + VALUE)));
        assertTrue(token.authorizes(List.of("bearer " + VALUE)));
        assertFalse(token.authorizes(List.of()));
        assertFalse(token.authorizes(List.of("Bearer " + VALUE, "Bearer " + VALUE)));
        assertFalse(token.authorizes(List.of("Basic " + VALUE)));
        assertFalse(token.authorizes(List.of("Bearer" + VALUE)));
        assertFalse(token.authorizes(List.of("Bearer " + VALUE.substring(1))));
        assertFalse(token.authorizes(List.of(VALUE)));
    }

    @Test
    void neverPrintsTheSecret() {
        assertFalse(AccessToken.of(VALUE).toString().contains(VALUE));
        assertThrows(IllegalArgumentException.class, () -> AccessToken.of("short"));
    }
}
