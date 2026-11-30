package io.github.mralireza82.wirelens.relay.application.port.out;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpSegment;

import java.io.IOException;
import java.util.function.Consumer;

/**
 * Watches TCP segments of the relay's own connections on the wire, so the network log can show what sockets never
 * see: SYN, SYN-ACK and ACK of the handshake, FIN and RST. Implementations need a packet-capture driver and
 * usually administrator rights, so the feature is optional: {@link #NONE} is used where none is available.
 */
public interface PacketTap {
    /** No capture available on this platform. */
    PacketTap NONE = (scope, sink) -> {
        throw new IOException("packet capture is not available on this platform");
    };

    /**
     * Starts delivering the TCP control segments (SYN, FIN, RST and pure ACKs) of connections to {@code listenPort}
     * and to {@code destination}, on a background thread, until the returned capture is closed.
     *
     * @throws IOException if capture cannot start; the message says why (e.g. administrator rights are needed)
     */
    Capture open(Scope scope, Consumer<TcpSegment> sink) throws IOException;

    /** What to watch: the proxy's listening port and the destination it forwards to. */
    record Scope(int listenPort, Endpoint destination) {
    }

    /** A running capture. */
    interface Capture extends AutoCloseable {
        @Override
        void close();
    }
}
