package io.github.mralireza82.wirelens.app.windows;

import java.nio.file.Path;

/**
 * Where WireLens keeps its data on Windows: {@code %LOCALAPPDATA%\WireLens} (database and logs). LOCALAPPDATA is
 * per user, writable without administrator rights and not synced by roaming profiles, so a portable copy run from
 * a USB stick or a read-only folder still works. {@code -Dwirelens.dataDir=...} overrides it (tests, demos).
 */
final class AppDirectories {
    private AppDirectories() {
    }

    static Path dataDirectory() {
        String override = System.getProperty("wirelens.dataDir");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        String local = System.getenv("LOCALAPPDATA");
        Path base = local != null && !local.isBlank() ? Path.of(local)
                : Path.of(System.getProperty("user.home"), "AppData", "Local");
        return base.resolve("WireLens");
    }
}
