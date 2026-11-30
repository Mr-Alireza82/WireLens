package io.github.mralireza82.wirelens.adapter.capture.windivert;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpFlag;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpSegment;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;

class TcpPacketParserTest {
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    @Test
    void readsAnIpv4Syn() {
        byte[] packet = ipv4(new byte[] {10, 0, 0, 5}, new byte[] {10, 0, 0, 2}, 51234, 9000, 0x02, 0);

        TcpSegment segment = TcpPacketParser.parse(packet, packet.length, NOW).orElseThrow();

        assertThat(segment.from()).isEqualTo(Endpoint.of("10.0.0.5", 51234));
        assertThat(segment.to()).isEqualTo(Endpoint.of("10.0.0.2", 9000));
        assertThat(segment.flags()).containsExactly(TcpFlag.SYN);
        assertThat(segment.sequence()).isEqualTo(0xF0000001L);
        assertThat(segment.acknowledgement()).isEqualTo(7);
        assertThat(segment.payloadBytes()).isZero();
        assertThat(segment.capturedAt()).isEqualTo(NOW);
    }

    @Test
    void namesSynAckInHandshakeOrder() {
        byte[] packet = ipv4(new byte[] {10, 0, 0, 2}, new byte[] {10, 0, 0, 5}, 9000, 51234, 0x12, 0);

        TcpSegment segment = TcpPacketParser.parse(packet, packet.length, NOW).orElseThrow();

        assertThat(segment.flags()).isEqualTo(EnumSet.of(TcpFlag.SYN, TcpFlag.ACK));
        assertThat(segment.flagText()).isEqualTo("SYN-ACK");
    }

    @Test
    void countsPayloadFromTheIpLengthEvenWhenOnlyTheHeadersWereCaptured() {
        byte[] packet = ipv4(new byte[] {10, 0, 0, 5}, new byte[] {10, 0, 0, 2}, 51234, 9000, 0x18, 500);

        TcpSegment segment = TcpPacketParser.parse(packet, 40, NOW).orElseThrow();

        assertThat(segment.payloadBytes()).isEqualTo(500);
        assertThat(segment.flagText()).isEqualTo("PSH-ACK");
    }

    @Test
    void readsAnIpv6FinAck() {
        byte[] source = new byte[16];
        source[15] = 1; // ::1
        byte[] packet = new byte[60];
        packet[0] = 0x60;
        packet[5] = 20; // payload length
        packet[6] = 6; // next header: TCP
        packet[7] = 64;
        System.arraycopy(source, 0, packet, 8, 16);
        System.arraycopy(source, 0, packet, 24, 16);
        tcp(packet, 40, 8583, 60000, 0x11);

        TcpSegment segment = TcpPacketParser.parse(packet, packet.length, NOW).orElseThrow();

        assertThat(segment.from()).isEqualTo(Endpoint.of("::1", 8583));
        assertThat(segment.to()).isEqualTo(Endpoint.of("::1", 60000));
        assertThat(segment.flagText()).isEqualTo("FIN-ACK");
    }

    @Test
    void ignoresAnythingThatIsNotWellFormedTcp() {
        byte[] udp = ipv4(new byte[] {10, 0, 0, 5}, new byte[] {10, 0, 0, 2}, 1, 2, 0x02, 0);
        udp[9] = 17;
        byte[] badOffset = ipv4(new byte[] {10, 0, 0, 5}, new byte[] {10, 0, 0, 2}, 1, 2, 0x02, 0);
        badOffset[20 + 12] = 0x20; // data offset 8 bytes: impossible

        assertThat(TcpPacketParser.parse(udp, udp.length, NOW)).isEmpty();
        assertThat(TcpPacketParser.parse(badOffset, badOffset.length, NOW)).isEmpty();
        assertThat(TcpPacketParser.parse(new byte[] {0x45}, 1, NOW)).isEmpty();
        assertThat(TcpPacketParser.parse(new byte[0], 0, NOW)).isEmpty();
        assertThat(TcpPacketParser.parse(new byte[40], 40, NOW)).isEmpty(); // version 0
    }

    private static byte[] ipv4(byte[] from, byte[] to, int fromPort, int toPort, int flags, int payload) {
        byte[] packet = new byte[40];
        int total = 40 + payload;
        packet[0] = 0x45;
        packet[2] = (byte) (total >>> 8);
        packet[3] = (byte) total;
        packet[8] = 64;
        packet[9] = 6;
        System.arraycopy(from, 0, packet, 12, 4);
        System.arraycopy(to, 0, packet, 16, 4);
        tcp(packet, 20, fromPort, toPort, flags);
        return packet;
    }

    private static void tcp(byte[] packet, int at, int fromPort, int toPort, int flags) {
        packet[at] = (byte) (fromPort >>> 8);
        packet[at + 1] = (byte) fromPort;
        packet[at + 2] = (byte) (toPort >>> 8);
        packet[at + 3] = (byte) toPort;
        packet[at + 4] = (byte) 0xF0; // sequence 0xF0000001
        packet[at + 7] = 1;
        packet[at + 11] = 7; // acknowledgement 7
        packet[at + 12] = 0x50; // data offset 20 bytes
        packet[at + 13] = (byte) flags;
    }
}
