package io.github.mralireza82.wirelens.adapter.capture.windivert;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.kernel.net.IpAddress;
import io.github.mralireza82.wirelens.kernel.net.Port;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpFlag;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpSegment;

import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Reads the IP and TCP headers of a captured packet (RFC 791, RFC 8200, RFC 9293). Plain Java, so it is tested on
 * every platform; anything that is not a well-formed TCP packet is ignored.
 */
final class TcpPacketParser {
    private static final int PROTOCOL_TCP = 6;

    private TcpPacketParser() {
    }

    static Optional<TcpSegment> parse(byte[] packet, int length, Instant capturedAt) {
        if (length < 1) {
            return Optional.empty();
        }
        int version = (packet[0] & 0xF0) >>> 4;
        int tcpStart;
        int ipPayloadEnd;
        byte[] source;
        byte[] destination;
        if (version == 4) {
            int headerLength = (packet[0] & 0x0F) * 4;
            if (length < 20 || headerLength < 20 || (packet[9] & 0xFF) != PROTOCOL_TCP) {
                return Optional.empty();
            }
            ipPayloadEnd = u16(packet, 2); // from the header: still right when only a snapshot was captured
            source = Arrays.copyOfRange(packet, 12, 16);
            destination = Arrays.copyOfRange(packet, 16, 20);
            tcpStart = headerLength;
        } else if (version == 6) {
            if (length < 40 || (packet[6] & 0xFF) != PROTOCOL_TCP) {
                return Optional.empty(); // extension headers before TCP are not expected on these flows
            }
            ipPayloadEnd = 40 + u16(packet, 4);
            source = Arrays.copyOfRange(packet, 8, 24);
            destination = Arrays.copyOfRange(packet, 24, 40);
            tcpStart = 40;
        } else {
            return Optional.empty();
        }
        if (length < tcpStart + 20 || ipPayloadEnd < tcpStart + 20) {
            return Optional.empty();
        }
        int dataOffset = ((packet[tcpStart + 12] & 0xF0) >>> 4) * 4;
        if (dataOffset < 20 || tcpStart + dataOffset > ipPayloadEnd) {
            return Optional.empty();
        }
        int bits = packet[tcpStart + 13] & 0xFF;
        Set<TcpFlag> flags = EnumSet.noneOf(TcpFlag.class);
        if ((bits & 0x01) != 0) {
            flags.add(TcpFlag.FIN);
        }
        if ((bits & 0x02) != 0) {
            flags.add(TcpFlag.SYN);
        }
        if ((bits & 0x04) != 0) {
            flags.add(TcpFlag.RST);
        }
        if ((bits & 0x08) != 0) {
            flags.add(TcpFlag.PSH);
        }
        if ((bits & 0x10) != 0) {
            flags.add(TcpFlag.ACK);
        }
        if ((bits & 0x20) != 0) {
            flags.add(TcpFlag.URG);
        }
        Endpoint from = new Endpoint(IpAddress.ofOctets(source), Port.of(u16(packet, tcpStart)));
        Endpoint to = new Endpoint(IpAddress.ofOctets(destination), Port.of(u16(packet, tcpStart + 2)));
        return Optional.of(new TcpSegment(capturedAt, from, to, flags, u32(packet, tcpStart + 4),
                u32(packet, tcpStart + 8), ipPayloadEnd - tcpStart - dataOffset));
    }

    private static int u16(byte[] b, int at) {
        return ((b[at] & 0xFF) << 8) | (b[at + 1] & 0xFF);
    }

    private static long u32(byte[] b, int at) {
        return ((long) u16(b, at) << 16) | u16(b, at + 2);
    }
}
