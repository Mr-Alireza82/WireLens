package io.github.mralireza82.wirelens.app.windows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.ConsoleHandler;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * Routes {@link System.Logger} output (backed by java.util.logging) to a rotating file in
 * {@code <data directory>/logs} and warnings to the console. No logging library needed. Several copies of the app
 * may run at once: java.util.logging locks each log file and a second copy writes to its own numbered file.
 */
final class Logging {
    /** Held strongly: java.util.logging forgets the level of a logger nobody references. */
    private static final Logger WIRELENS = Logger.getLogger("io.github.mralireza82.wirelens");

    private Logging() {
    }

    static void configure(Path dataDirectory) {
        System.setProperty("java.util.logging.SimpleFormatter.format",
                "%1$tF %1$tT.%1$tL %4$-7s [%3$s] %5$s%6$s%n");
        Logger root = Logger.getLogger("");
        for (var handler : root.getHandlers()) {
            root.removeHandler(handler);
        }
        // -Dwirelens.logLevel=FINE (set by the debug build) shows everything in the console window.
        Level consoleLevel = Level.parse(System.getProperty("wirelens.logLevel", "WARNING"));
        ConsoleHandler console = new ConsoleHandler();
        console.setLevel(consoleLevel);
        root.addHandler(console);
        try {
            Path folder = dataDirectory.resolve("logs");
            Files.createDirectories(folder);
            FileHandler file = new FileHandler(folder.resolve("wirelens-%g.log").toString(), 2_000_000, 5, true);
            file.setFormatter(new SimpleFormatter());
            file.setLevel(Level.INFO);
            root.addHandler(file);
        } catch (IOException | SecurityException e) {
            root.log(Level.WARNING, "File logging disabled: " + e.getMessage());
        }
        root.setLevel(Level.INFO);
        // Detailed levels apply to WireLens' own loggers only, not to JavaFX internals.
        WIRELENS.setLevel(
                consoleLevel.intValue() < Level.INFO.intValue() ? consoleLevel : Level.INFO);
    }
}
