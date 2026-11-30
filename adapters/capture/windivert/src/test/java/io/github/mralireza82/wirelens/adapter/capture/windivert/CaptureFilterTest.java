package io.github.mralireza82.wirelens.adapter.capture.windivert;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.relay.application.port.out.PacketTap;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CaptureFilterTest {
    @Test
    void watchesControlSegmentsOnTheListenPortAndToTheDestination() {
        String filter = CaptureFilter.of(new PacketTap.Scope(9000, Endpoint.of("10.0.0.9", 8583)));

        assertThat(filter).isEqualTo("tcp and (tcp.Syn or tcp.Fin or tcp.Rst or (tcp.Ack and tcp.PayloadLength == 0))"
                + " and (tcp.SrcPort == 9000 or tcp.DstPort == 9000"
                + " or (ip.DstAddr == 10.0.0.9 and tcp.DstPort == 8583)"
                + " or (ip.SrcAddr == 10.0.0.9 and tcp.SrcPort == 8583))");
    }

    @Test
    void usesIpv6FieldsForAnIpv6Destination() {
        String filter = CaptureFilter.of(new PacketTap.Scope(9000, Endpoint.of("::1", 8583)));

        assertThat(filter).contains("(ipv6.DstAddr == ::1 and tcp.DstPort == 8583)")
                .contains("(ipv6.SrcAddr == ::1 and tcp.SrcPort == 8583)")
                .doesNotContain("[");
    }
}
