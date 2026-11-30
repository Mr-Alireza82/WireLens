package io.github.mralireza82.wirelens.relay.application.netlog;

import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.kernel.id.ConnectionId;
import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.relay.application.port.out.PacketTap;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyState;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyStatus;
import io.github.mralireza82.wirelens.relay.domain.intercept.HeldMessage;
import io.github.mralireza82.wirelens.relay.domain.intercept.HoldId;
import io.github.mralireza82.wirelens.relay.domain.traffic.DataOrigin;
import io.github.mralireza82.wirelens.relay.domain.traffic.Direction;
import io.github.mralireza82.wirelens.relay.domain.traffic.FailureStage;
import io.github.mralireza82.wirelens.relay.domain.traffic.Link;
import io.github.mralireza82.wirelens.relay.domain.traffic.Side;
import io.github.mralireza82.wirelens.relay.domain.traffic.TrafficEvent;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpFlag;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpSegment;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.text.MessageFormat;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class NetworkLogTest {
    private static final Instant T0 = Instant.parse("2026-11-30T12:00:00Z");
    private static final ConnectionId ID = new ConnectionId(3);
    private static final Endpoint SOURCE = Endpoint.of("10.0.0.5", 51234);
    private static final Endpoint PROXY = Endpoint.of("10.0.0.2", 9000);
    private static final Endpoint PROXY_OUT = Endpoint.of("10.0.0.2", 60001);
    private static final Endpoint DESTINATION = Endpoint.of("10.0.0.9", 8583);
    private static final Link SOURCE_LEG = new Link(ID, Side.SOURCE, PROXY, SOURCE);
    private static final Link DESTINATION_LEG = new Link(ID, Side.DESTINATION, PROXY_OUT, DESTINATION);

    private final RecordingLogger logger = new RecordingLogger(System.Logger.Level.DEBUG);
    private final FakeTap tap = new FakeTap();
    private final NetworkLog log = new NetworkLog(tap, logger);

    @Test
    void namesEveryEndOfAnOpenedConnectionAndReadsTheHandshakesFromTheSockets() {
        log.publish(new TrafficEvent.ConnectionOpened(T0, SOURCE_LEG));
        log.publish(new TrafficEvent.ConnectionOpened(T0.plusNanos(1_300_000), DESTINATION_LEG));

        assertThat(logger.lines).containsExactly(
                "INFO tcp  handshake  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) · SYN, SYN-ACK, ACK (accepted)",
                "INFO tcp  handshake  proxy(10.0.0.2:60001) → destination(10.0.0.9:8583) · SYN, SYN-ACK, ACK in 1.3 ms",
                "INFO #3 opened  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) → destination(10.0.0.9:8583)");
    }

    @Test
    void readsFinAndRstFromTheSocketsWithoutPacketCapture() {
        open();
        logger.lines.clear();
        log.publish(new TrafficEvent.StreamEnded(T0, SOURCE_LEG, Direction.INBOUND));
        log.publish(new TrafficEvent.StreamEnded(T0, DESTINATION_LEG, Direction.OUTBOUND));
        log.publish(new TrafficEvent.ConnectionFailed(T0, Side.DESTINATION, Optional.of(ID),
                Optional.of(DESTINATION), FailureStage.READ, "Connection reset"));

        assertThat(logger.lines).containsExactly(
                "INFO tcp  FIN        source(10.0.0.5:51234) → proxy(10.0.0.2:9000)",
                "INFO tcp  FIN        proxy(10.0.0.2:60001) → destination(10.0.0.9:8583)",
                "INFO tcp  RST        destination(10.0.0.9:8583) → proxy(10.0.0.2:60001)",
                "INFO #3 failed  read destination(10.0.0.9:8583): Connection reset");
    }

    @Test
    void leavesTcpLinesToPacketCaptureWhenItRuns() {
        log.onStatus(running());
        logger.lines.clear();
        open();
        log.publish(new TrafficEvent.StreamEnded(T0, SOURCE_LEG, Direction.INBOUND));

        assertThat(logger.lines).containsExactly(
                "INFO #3 opened  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) → destination(10.0.0.9:8583)");
    }

    @Test
    void reportsWhoClosedTheConnectionHowLongItLastedAndTheTotals() {
        open();
        logger.lines.clear();
        log.publish(new TrafficEvent.ConnectionClosed(T0, DESTINATION_LEG, 512, 480, Duration.ofMillis(2100),
                "destination closed the connection"));
        log.publish(new TrafficEvent.ConnectionClosed(T0, SOURCE_LEG, 480, 512, Duration.ofMillis(2100),
                "client closed the connection"));

        assertThat(logger.lines).last().isEqualTo("INFO #3 closed by source after 2.1 s · 480 B in / 512 B out");
        assertThat(logger.lines).hasSize(1); // one closed line per connection
    }

    @Test
    void labelsDataAsEventsWithEndsAndSizeButNoBytes() {
        open();
        logger.lines.clear();
        log.publish(data(SOURCE_LEG, Direction.INBOUND, 48, DataOrigin.RELAYED));
        log.publish(data(DESTINATION_LEG, Direction.OUTBOUND, 48, DataOrigin.RELAYED));
        log.publish(data(DESTINATION_LEG, Direction.INBOUND, 2048, DataOrigin.RELAYED));
        log.publish(data(SOURCE_LEG, Direction.OUTBOUND, 21, DataOrigin.INJECTED));

        assertThat(logger.lines).containsExactly(
                "DEBUG #3 event: source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B",
                "DEBUG #3 event: destination(10.0.0.9:8583) → source(10.0.0.5:51234) 2.0 KB",
                "DEBUG #3 event: typed · proxy → source(10.0.0.5:51234) 21 B");
    }

    @Test
    void keepsDataEventsOutOfAnInfoLog() {
        RecordingLogger info = new RecordingLogger(System.Logger.Level.INFO);
        NetworkLog quiet = new NetworkLog(tap, info);
        quiet.publish(data(SOURCE_LEG, Direction.INBOUND, 48, DataOrigin.RELAYED));

        assertThat(info.lines).isEmpty();
    }

    @Test
    void describesHoldDecisions() {
        open();
        logger.lines.clear();
        HeldMessage message = new HeldMessage(new HoldId(2), T0, SOURCE_LEG, Payload.copyOf(new byte[48]));
        log.held(message);
        log.forwarded(message, Payload.copyOf(new byte[52]), true);
        log.forwarded(message, message.payload(), false);
        log.dropped(message);

        String flow = "source(10.0.0.5:51234) → destination(10.0.0.9:8583)";
        assertThat(logger.lines).containsExactly(
                "DEBUG #3 event: held H2 · " + flow + " 48 B",
                "DEBUG #3 event: edited and forwarded H2 · " + flow + " 48 B → 52 B",
                "DEBUG #3 event: forwarded H2 · " + flow + " 48 B",
                "DEBUG #3 event: dropped H2 · " + flow + " 48 B");
    }

    @Test
    void namesTheEndsOfAFailedConnect() {
        log.publish(new TrafficEvent.ConnectionOpened(T0, SOURCE_LEG));
        logger.lines.clear();
        log.publish(new TrafficEvent.ConnectionFailed(T0, Side.DESTINATION, Optional.of(ID),
                Optional.of(DESTINATION), FailureStage.CONNECT, "Connection refused"));

        assertThat(logger.lines).containsExactly(
                "INFO tcp  RST        destination(10.0.0.9:8583) → proxy · answered our SYN (refused)",
                "INFO #3 failed  source(10.0.0.5:51234) → proxy(10.0.0.2:9000)"
                + " ✕ destination(10.0.0.9:8583): Connection refused");
    }

    @Test
    void capturesWhileRunningAndShowsTheThreeWayHandshake() {
        log.onStatus(running());
        assertThat(tap.scope).isEqualTo(new PacketTap.Scope(9000, DESTINATION));
        assertThat(logger.lines).containsExactly(
                "INFO tcp  packet capture on: every SYN, SYN-ACK, ACK, FIN and RST");
        logger.lines.clear();

        tap.sink.accept(segment(0, SOURCE, PROXY, TcpFlag.SYN));
        tap.sink.accept(segment(1, PROXY, SOURCE, TcpFlag.SYN, TcpFlag.ACK));
        tap.sink.accept(segment(2, SOURCE, PROXY, TcpFlag.ACK));
        tap.sink.accept(segment(3, SOURCE, PROXY, TcpFlag.ACK)); // ordinary ACK: not shown
        tap.sink.accept(segment(4, PROXY_OUT, DESTINATION, TcpFlag.SYN));
        tap.sink.accept(segment(5, DESTINATION, PROXY_OUT, TcpFlag.RST, TcpFlag.ACK));

        assertThat(logger.lines).containsExactly(
                "INFO tcp  SYN        source(10.0.0.5:51234) → proxy(10.0.0.2:9000)",
                "INFO tcp  SYN-ACK    proxy(10.0.0.2:9000) → source(10.0.0.5:51234)",
                "INFO tcp  ACK        source(10.0.0.5:51234) → proxy(10.0.0.2:9000) · handshake complete in 2.0 ms",
                "INFO tcp  SYN        proxy(10.0.0.2:60001) → destination(10.0.0.9:8583)",
                "INFO tcp  RST-ACK    destination(10.0.0.9:8583) → proxy(10.0.0.2:60001)");
    }

    @Test
    void stopsCapturingWhenTheProxyStops() {
        log.onStatus(running());
        log.onStatus(running()); // same scope: nothing reopened
        log.onStatus(ProxyStatus.stopped(T0));

        assertThat(tap.opened).isEqualTo(1);
        assertThat(tap.closed).isEqualTo(1);
    }

    @Test
    void saysOnceWhyHandshakesAreMissing() {
        NetworkLog noCapture = new NetworkLog(PacketTap.NONE, logger);
        noCapture.onStatus(running());

        assertThat(logger.lines).singleElement().asString()
                .startsWith("INFO tcp  packet capture off (").endsWith("come from the relay's sockets");
    }

    private void open() {
        log.publish(new TrafficEvent.ConnectionOpened(T0, SOURCE_LEG));
        log.publish(new TrafficEvent.ConnectionOpened(T0, DESTINATION_LEG));
    }

    private static TrafficEvent.DataTransferred data(Link link, Direction direction, int size, DataOrigin origin) {
        return new TrafficEvent.DataTransferred(T0, link, direction, Payload.copyOf(new byte[size]), origin);
    }

    private static ProxyStatus running() {
        return new ProxyStatus(ProxyState.RUNNING, Optional.of(PROXY), Optional.of(DESTINATION), T0,
                Optional.empty());
    }

    private static TcpSegment segment(int millis, Endpoint from, Endpoint to, TcpFlag... flags) {
        Set<TcpFlag> set = EnumSet.noneOf(TcpFlag.class);
        set.addAll(List.of(flags));
        return new TcpSegment(T0.plusMillis(millis), from, to, set, 1, 1, 0);
    }

    private static final class FakeTap implements PacketTap {
        PacketTap.Scope scope;
        Consumer<TcpSegment> sink;
        int opened;
        int closed;

        @Override
        public Capture open(Scope scope, Consumer<TcpSegment> sink) throws IOException {
            this.scope = scope;
            this.sink = sink;
            opened++;
            return () -> closed++;
        }
    }

    /** Collects "LEVEL message" lines. */
    private static final class RecordingLogger implements System.Logger {
        final List<String> lines = new ArrayList<>();
        private final Level threshold;

        RecordingLogger(Level threshold) {
            this.threshold = threshold;
        }

        @Override
        public String getName() {
            return "test";
        }

        @Override
        public boolean isLoggable(Level level) {
            return level.getSeverity() >= threshold.getSeverity();
        }

        @Override
        public void log(Level level, ResourceBundle bundle, String msg, Throwable thrown) {
            if (isLoggable(level)) {
                lines.add(level.getName() + " " + msg);
            }
        }

        @Override
        public void log(Level level, ResourceBundle bundle, String format, Object... params) {
            if (isLoggable(level)) {
                lines.add(level.getName() + " " + (params == null ? format : MessageFormat.format(format, params)));
            }
        }

        @Override
        public void log(Level level, Supplier<String> msgSupplier) {
            log(level, null, msgSupplier.get(), (Throwable) null);
        }
    }
}
