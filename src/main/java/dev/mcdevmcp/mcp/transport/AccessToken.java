package dev.mcdevmcp.mcp.transport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The secret an HTTP client presents as {@code Authorization: Bearer <token>}. It lives in a file in the
 * user's own settings directory, so every client the user configures can read it and other accounts on the
 * machine cannot. The value never appears in {@link #toString()}.
 */
public value class AccessToken {
    private static final int RANDOM_BYTES = 32;
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String SCHEME = "bearer";

    private final byte[] secret;

    private AccessToken(String value) {
        this.secret = value.getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * Reads the token, creating the file with a new random token the first time. A file that exists but does
     * not hold a token is reported rather than replaced, because replacing it would lock out configured clients.
     */
    public static AccessToken loadOrCreate(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        if (Files.notExists(file)) {
            create(file);
        }
        return parse(file);
    }

    /**
     * Reads the token without creating one: a client of a running server needs the token that server holds,
     * and a new one would not be it.
     */
    public static Optional<AccessToken> read(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        return Files.exists(file) ? Optional.of(parse(file)) : Optional.empty();
    }

    private static AccessToken parse(Path file) throws IOException {
        String value = Files.readString(file, StandardCharsets.US_ASCII).strip();
        if (!FORMAT.matcher(value).matches()) {
            throw new IOException("The HTTP access token in " + file + " is malformed; delete the file to create a new token, then update the clients that use it");
        }
        return new AccessToken(value);
    }

    static AccessToken of(String value) {
        if (!FORMAT.matcher(Objects.requireNonNull(value, "value")).matches()) {
            throw new IllegalArgumentException("An access token is 43 base64url characters");
        }
        return new AccessToken(value);
    }

    private static void create(Path file) throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        byte[] random = new byte[RANDOM_BYTES];
        new SecureRandom().nextBytes(random);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        Path staged = directory.getFileSystem().supportedFileAttributeViews().contains("posix") ? Files.createTempFile(directory, "http-token", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) : Files.createTempFile(directory, "http-token", ".tmp");
        try {
            Files.writeString(staged, value + System.lineSeparator(), StandardCharsets.US_ASCII);
            // A hard link appears complete and never replaces an existing file; an atomic move on Windows would.
            try {
                Files.createLink(file, staged);
            } catch (UnsupportedOperationException _) {
                Files.move(staged, file);
            }
        } catch (FileAlreadyExistsException _) {
            // Another server created it first; its token is the one clients will use.
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    /**
     * Whether the {@code Authorization} header lines of a request present this token. Exactly one line is
     * accepted: intermediaries disagree on which copy of a repeated header counts.
     */
    boolean authorizes(List<String> authorizationHeaders) {
        if (authorizationHeaders.size() != 1) {
            return false;
        }
        String header = authorizationHeaders.getFirst();
        int space = header.indexOf(' ');
        if (space < 0 || !header.substring(0, space).toLowerCase(Locale.ROOT).equals(SCHEME)) {
            return false;
        }
        byte[] presented = header.substring(space + 1).strip().getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(secret, presented);
    }

    /**
     * The {@code Authorization} header value that presents this token.
     */
    String authorization() {
        return "Bearer " + new String(secret, StandardCharsets.US_ASCII);
    }

    @Override
    public String toString() {
        return "AccessToken[redacted]";
    }
}
