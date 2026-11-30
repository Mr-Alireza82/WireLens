package io.github.mralireza82.wirelens.adapter.capture.windivert;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import io.github.mralireza82.wirelens.relay.application.port.out.PacketTap;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpSegment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * {@link PacketTap} on Windows through the WinDivert driver, in sniff mode: packets are copied, never delayed,
 * blocked or changed, so the relay works exactly the same with or without it. WinDivert loads its driver on first
 * use, which Windows allows only for administrators; otherwise {@link #open} explains that and the app carries on.
 */
public final class WinDivertTap implements PacketTap {
    private static final System.Logger LOG = System.getLogger(WinDivertTap.class.getName());
    private static final int SNAPSHOT = 128; // IPv6 + TCP headers with options fit; payload is not needed
    private static final int ERROR_NO_DATA = 232;

    private final Path folder;
    private final Clock clock;
    private WinDivertLibrary library;

    /** @param folder where WinDivert.dll and WinDivert64.sys are */
    public WinDivertTap(Path folder, Clock clock) {
        this.folder = Objects.requireNonNull(folder, "folder");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public synchronized Capture open(Scope scope, Consumer<TcpSegment> sink) throws IOException {
        WinDivertLibrary lib = library();
        String filter = CaptureFilter.of(scope);
        Pointer handle = lib.WinDivertOpen(filter, WinDivertLibrary.LAYER_NETWORK, (short) 0,
                WinDivertLibrary.FLAG_SNIFF | WinDivertLibrary.FLAG_RECV_ONLY);
        if (handle == null || Pointer.nativeValue(handle) == -1L) {
            throw new IOException(explain(Native.getLastError()));
        }
        LOG.log(System.Logger.Level.DEBUG, "WinDivert capturing: " + filter);
        Thread reader = Thread.ofPlatform().daemon().name("wirelens-tcp-capture")
                .start(() -> receive(lib, handle, sink));
        return () -> {
            lib.WinDivertShutdown(handle, WinDivertLibrary.SHUTDOWN_BOTH);
            try {
                reader.join(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            lib.WinDivertClose(handle);
        };
    }

    private void receive(WinDivertLibrary lib, Pointer handle, Consumer<TcpSegment> sink) {
        Memory packet = new Memory(65_535);
        Memory address = new Memory(WinDivertLibrary.ADDRESS_SIZE);
        IntByReference length = new IntByReference();
        byte[] headers = new byte[SNAPSHOT];
        while (true) {
            if (!lib.WinDivertRecv(handle, packet, (int) packet.size(), length, address)) {
                int error = Native.getLastError();
                if (error != ERROR_NO_DATA) {
                    LOG.log(System.Logger.Level.WARNING, "Packet capture stopped: " + explain(error));
                }
                return;
            }
            int n = Math.min(length.getValue(), SNAPSHOT);
            packet.read(0, headers, 0, n);
            // the IP header's total length still describes the whole packet, so payload sizes stay correct
            try {
                TcpPacketParser.parse(headers, n, clock.instant()).ifPresent(sink);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "Network log failed on a captured packet", e);
            }
        }
    }

    private WinDivertLibrary library() throws IOException {
        if (library != null) {
            return library;
        }
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            throw new IOException("packet capture with WinDivert works on Windows only");
        }
        Path dll = folder.resolve("WinDivert.dll");
        if (!Files.isRegularFile(dll) || !Files.isRegularFile(folder.resolve("WinDivert64.sys"))) {
            throw new IOException("WinDivert.dll and WinDivert64.sys are missing in " + folder);
        }
        try {
            library = Native.load(dll.toAbsolutePath().toString(), WinDivertLibrary.class);
        } catch (UnsatisfiedLinkError e) {
            throw new IOException("cannot load " + dll + ": " + e.getMessage(), e);
        }
        return library;
    }

    /** Windows error codes from WinDivertOpen, in words the user can act on. */
    static String explain(int error) {
        return switch (error) {
            case 5 -> "capturing packets needs administrator rights (right-click WireLens.exe → Run as"
                    + " administrator)";
            case 2, 3 -> "the WinDivert driver files are missing next to WireLens";
            case 577 -> "Windows refused the WinDivert driver's signature";
            case 654 -> "another program loaded an older WinDivert driver; restart Windows or close that program";
            case 1060 -> "the WinDivert driver service is missing";
            case 1275 -> "the WinDivert driver was blocked (security software or Windows policy)";
            case 1753 -> "the Windows Base Filtering Engine service is not running";
            case 87 -> "WinDivert rejected the capture filter";
            default -> "WinDivert failed with Windows error " + error;
        };
    }
}
