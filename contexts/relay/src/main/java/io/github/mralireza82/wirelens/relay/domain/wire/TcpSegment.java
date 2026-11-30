package io.github.mralireza82.wirelens.relay.domain.wire;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * One TCP segment as seen on the wire (below the sockets), e.g. a SYN of the three-way handshake. Only the header
 * facts are kept; the payload itself is never copied.
 *
 * @param payloadBytes length of the segment's data (0 for handshake and pure ACK segments)
 */
public record TcpSegment(Instant capturedAt, Endpoint from, Endpoint to, Set<TcpFlag> flags, long sequence,
                         long acknowledgement, int payloadBytes) {
    public TcpSegment {
        Objects.requireNonNull(capturedAt, "capturedAt");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        flags = Set.copyOf(flags);
    }

    public boolean has(TcpFlag flag) {
        return flags.contains(flag);
    }

    /** Flags in the usual reading order: {@code SYN-ACK}, {@code FIN-ACK}, {@code RST}, {@code ACK}. */
    public String flagText() {
        StringBuilder text = new StringBuilder();
        for (TcpFlag flag : new TcpFlag[] {TcpFlag.SYN, TcpFlag.FIN, TcpFlag.RST, TcpFlag.PSH, TcpFlag.URG,
                TcpFlag.ACK}) {
            if (flags.contains(flag)) {
                text.append(text.isEmpty() ? "" : "-").append(flag);
            }
        }
        return text.toString();
    }
}
