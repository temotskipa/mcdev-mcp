package dev.mcdevmcp.storage;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConfigPathsTest {
    @Test
    void keepsSettingsOutsideTheCacheOnEverySystem() {
        Path macHome = Path.of("/Users/alex");
        Path linuxHome = Path.of("/home/alex");
        Path windowsHome = Path.of("C:/Users/alex");
        Path windowsToken = Path.of("C:/Users/alex/AppData/Local/mcdev-mcp/http-token");

        assertEquals(Path.of("/Users/alex/Library/Application Support/mcdev-mcp/http-token"), ConfigPaths.forEnvironment("Mac OS X", Map.of(), macHome).httpToken());
        assertEquals(Path.of("/home/alex/.config/mcdev-mcp/http-token"), ConfigPaths.forEnvironment("Linux", Map.of(), linuxHome).httpToken());
        assertEquals(Path.of("/etc/alex/mcdev-mcp/http-token"), ConfigPaths.forEnvironment("Linux", Map.of("XDG_CONFIG_HOME", "/etc/alex"), linuxHome).httpToken());
        assertEquals(windowsToken, ConfigPaths.forEnvironment("Windows 11", Map.of("LOCALAPPDATA", "C:/Users/alex/AppData/Local"), windowsHome).httpToken());
        assertEquals(windowsToken, ConfigPaths.forEnvironment("Windows 11", Map.of(), windowsHome).httpToken());
    }

    @Test
    void keepsTheServerRecordAndLogBesideTheToken() {
        ConfigPaths paths = ConfigPaths.forEnvironment("Windows 11", Map.of(), Path.of("C:/Users/alex"));

        assertEquals(Path.of("C:/Users/alex/AppData/Local/mcdev-mcp/http-server.json"), paths.httpServer());
        assertEquals(Path.of("C:/Users/alex/AppData/Local/mcdev-mcp/http-server.log"), paths.httpServerLog());
    }
}
