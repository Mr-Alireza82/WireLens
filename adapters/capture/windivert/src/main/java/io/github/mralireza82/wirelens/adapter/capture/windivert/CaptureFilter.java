package io.github.mralireza82.wirelens.adapter.capture.windivert;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.kernel.net.IpFamily;
import io.github.mralireza82.wirelens.relay.application.port.out.PacketTap;

/**
 * The WinDivert filter for one relay: only TCP control segments (SYN, FIN, RST and pure ACKs; no data packets, so
 * a busy relay costs almost nothing) on the listening port or to and from the destination.
 */
final class CaptureFilter {
    private CaptureFilter() {
    }

    static String of(PacketTap.Scope scope) {
        Endpoint destination = scope.destination();
        String ip = destination.address().family() == IpFamily.IPV4 ? "ip" : "ipv6";
        String address = destination.address().toString();
        int port = destination.port().value();
        return "tcp and (tcp.Syn or tcp.Fin or tcp.Rst or (tcp.Ack and tcp.PayloadLength == 0))"
                + " and (tcp.SrcPort == " + scope.listenPort() + " or tcp.DstPort == " + scope.listenPort()
                + " or (" + ip + ".DstAddr == " + address + " and tcp.DstPort == " + port + ")"
                + " or (" + ip + ".SrcAddr == " + address + " and tcp.SrcPort == " + port + "))";
    }
}
