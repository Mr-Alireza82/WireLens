package io.github.mralireza82.wirelens.di.dagger;

import io.github.mralireza82.wirelens.presentation.traffic.settings.SettingsRepository;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * What the platform's Main decides at start-up and hands to the component.
 *
 * @param dataDirectory    where this platform keeps the database and logs (on Windows {@code %LOCALAPPDATA%\WireLens})
 * @param settingsOverride settings to use instead of the database (demo mode keeps nothing on disk)
 * @param packetCapture    the folder holding the WinDivert driver, when this build ships it; without it the network
 *                         log shows connections but not TCP handshakes
 */
public record LaunchOptions(Path dataDirectory, Optional<SettingsRepository> settingsOverride,
                            Optional<Path> packetCapture) {
    public LaunchOptions {
        Objects.requireNonNull(dataDirectory, "dataDirectory");
        Objects.requireNonNull(settingsOverride, "settingsOverride");
        Objects.requireNonNull(packetCapture, "packetCapture");
    }

    /** Options without packet capture. */
    public LaunchOptions(Path dataDirectory, Optional<SettingsRepository> settingsOverride) {
        this(dataDirectory, settingsOverride, Optional.empty());
    }

    public Path database() {
        return dataDirectory.resolve("wirelens.db");
    }
}
