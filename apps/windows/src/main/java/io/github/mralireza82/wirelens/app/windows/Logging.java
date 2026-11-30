package io.github.mralireza82.wirelens.app.windows;

import com.sun.jna.Library;
import com.sun.jna.Native;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.logging.ConsoleHandler;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * Routes {@link System.Logger} output (backed by java.util.logging) to a rotating file in
 * {@code <data directory>/logs} and to the console. No logging library needed. Several copies of the app may run at
 * once: java.util.logging locks each log file and a second copy writes to its own numbered file.
 *
 * <p>The console is a <b>network-layer log</b>: it shows the network logger ({@code NetworkLog}) down to the
 * console level, in a compact {@code time  message} form, and everything else only from WARNING up. The debug build
 * sets {@code -Dwirelens.logLevel=FINE}, which adds each data event and hold decision; the release build keeps the
 * console at WARNING. The file always records INFO and up: connections, handshakes and problems.
 */
final class Logging {
    /** Held strongly: java.util.logging forgets the level of a logger nobody references. */
    private static final Logger WIRELENS = Logger.getLogger("io.github.mralireza82.wirelens");
    private static final String NETWORK = "io.github.mralireza82.wirelens.network";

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
        if (useUtf8Console()) {
            try {
                console.setEncoding(StandardCharsets.UTF_8.name());
            } catch (UnsupportedEncodingException e) {
                throw new IllegalStateException("UTF-8 is always available", e);
            }
        }
        console.setLevel(consoleLevel);
        console.setFilter(record -> isNetwork(record)
                || record.getLevel().intValue() >= Math.max(Level.WARNING.intValue(), consoleLevel.intValue()));
        console.setFormatter(new ConsoleFormat());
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

    /** Kernel32's code-page switch, enough to show → and · in the debug build's console window. */
    private interface Kernel32 extends Library {
        boolean SetConsoleOutputCP(int codePage);
    }

    /**
     * A Windows console starts in an old code page (437, 1252...) that has no → or ·, so the network log would
     * show "?" there. Switching the console to UTF-8 (65001) fixes it; elsewhere the platform encoding is kept.
     */
    private static boolean useUtf8Console() {
        if (System.console() == null
                || !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return false;
        }
        try {
            return Native.load("kernel32", Kernel32.class).SetConsoleOutputCP(65001);
        } catch (UnsatisfiedLinkError | RuntimeException e) {
            return false;
        }
    }

    private static boolean isNetwork(LogRecord record) {
        return NETWORK.equals(record.getLoggerName());
    }

    /** {@code 17:03:12.481  #3 opened ...} for network lines; level and logger for anything else. */
    private static final class ConsoleFormat extends Formatter {
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

        @Override
        public String format(LogRecord record) {
            String time = TIME.format(record.getInstant().atZone(ZoneId.systemDefault()));
            StringBuilder line = new StringBuilder(time).append("  ");
            if (!isNetwork(record)) {
                line.append(record.getLevel().getName()).append(" [").append(record.getLoggerName()).append("] ");
            }
            line.append(formatMessage(record)).append(System.lineSeparator());
            if (record.getThrown() != null) {
                StringWriter trace = new StringWriter();
                record.getThrown().printStackTrace(new PrintWriter(trace));
                line.append(trace);
            }
            return line.toString();
        }
    }
}
