package dev.mcdevmcp.storage;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Where the server keeps per-user settings that must outlive the cache: an operating system may
 * purge a cache directory, and a regenerated secret would lock out every configured client.
 */
public value record ConfigPaths(Path configRoot) {
    public ConfigPaths {
        configRoot = Objects.requireNonNull(configRoot, "configRoot").normalize();
    }

    public static ConfigPaths forEnvironment(String osName, Map<String, String> env, Path home) {
        Objects.requireNonNull(osName, "osName");
        Objects.requireNonNull(env, "env");
        Objects.requireNonNull(home, "home");
        String normalizedOsName = osName.toLowerCase(Locale.ROOT);
        if (normalizedOsName.contains("mac") || normalizedOsName.contains("darwin")) {
            return new ConfigPaths(home.resolve("Library").resolve("Application Support").resolve("mcdev-mcp"));
        }
        if (normalizedOsName.contains("win")) {
            return new ConfigPaths(configured(env, "LOCALAPPDATA", home.resolve("AppData").resolve("Local")).resolve("mcdev-mcp"));
        }
        return new ConfigPaths(configured(env, "XDG_CONFIG_HOME", home.resolve(".config")).resolve("mcdev-mcp"));
    }

    private static Path configured(Map<String, String> env, String name, Path fallback) {
        String value = env.get(name);
        return value == null || value.isBlank() ? fallback : Path.of(value);
    }

    /**
     * The bearer token HTTP clients present.
     */
    public Path httpToken() {
        return configRoot.resolve("http-token");
    }

    /**
     * Where a running HTTP server records its process and endpoint, so that {@code stop} and a second
     * {@code serve --http} can find it.
     */
    public Path httpServer() {
        return configRoot.resolve("http-server.json");
    }

    /**
     * The HTTP server's log: when it served and stopped, and why it could not start. A server started at
     * logon has no console, so this is the only place its messages reach.
     */
    public Path httpServerLog() {
        return configRoot.resolve("http-server.log");
    }
}
