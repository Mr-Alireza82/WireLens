package io.github.mralireza82.wirelens.relay.application.netlog;

import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.kernel.id.ConnectionId;
import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.relay.application.intercept.HoldListener;
import io.github.mralireza82.wirelens.relay.application.port.out.PacketTap;
import io.github.mralireza82.wirelens.relay.application.port.out.TrafficEventSink;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyState;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyStatus;
import io.github.mralireza82.wirelens.relay.domain.intercept.HeldMessage;
import io.github.mralireza82.wirelens.relay.domain.traffic.DataOrigin;
import io.github.mralireza82.wirelens.relay.domain.traffic.Direction;
import io.github.mralireza82.wirelens.relay.domain.traffic.FailureStage;
import io.github.mralireza82.wirelens.relay.domain.traffic.Link;
import io.github.mralireza82.wirelens.relay.domain.traffic.Side;
import io.github.mralireza82.wirelens.relay.domain.traffic.TrafficEvent;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpFlag;
import io.github.mralireza82.wirelens.relay.domain.wire.TcpSegment;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The network-layer log: one readable line per thing that happens on the wire, written to the logger
 * {@value #LOGGER} (the debug build's console shows it live).
 *
 * <pre>
 * tcp  SYN        source(10.0.0.5:51234) → proxy(10.0.0.2:9000)
 * tcp  SYN-ACK    proxy(10.0.0.2:9000) → source(10.0.0.5:51234)
 * tcp  ACK        source(10.0.0.5:51234) → proxy(10.0.0.2:9000) · handshake complete in 0.4 ms
 * #3 opened  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) → destination(10.0.0.9:8583)
 * #3 event: source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B
 * #3 event: held H2 · source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B
 * #3 closed by source after 2.1 s · 480 B in / 512 B out
 * </pre>
 *
 * The {@code tcp} lines have two sources. With packet capture (WinDivert, administrator rights) every SYN,
 * SYN-ACK, ACK, FIN and RST is a real packet. Without it they are read from the relay's own sockets, which needs
 * no rights: a finished {@code connect} is a completed handshake (timed from the client's arrival), an accepted
 * client is one Windows already completed, end of stream is the peer's FIN, a half-close is ours, "connection
 * reset" is an RST and "connection refused" is an RST answering our SYN:
 *
 * <pre>
 * tcp  handshake  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) · SYN, SYN-ACK, ACK (accepted)
 * tcp  handshake  proxy(10.0.0.2:60001) → destination(10.0.0.9:8583) · SYN, SYN-ACK, ACK in 1.3 ms
 * tcp  FIN        source(10.0.0.5:51234) → proxy(10.0.0.2:9000)
 * </pre>
 *
 * Connections, failures and TCP lines are INFO; data events and hold decisions are FINE (DEBUG), so the
 * normal log file stays small while the debug console shows everything. Payload bytes are never logged.
 *
 * <p>Thread safety: called from relay threads, the capture thread and the UI; all state is in concurrent maps.
 */
public final class NetworkLog implements TrafficEventSink, HoldListener {
    public static final String LOGGER = "io.github.mralireza82.wirelens.network";
    private static final int MAX_PENDING_HANDSHAKES = 10_000;

    /** The three ends of one relayed connection, filled in as its legs open. */
    private record Route(Instant arrivedAt, Endpoint source, Endpoint proxy, Endpoint outbound,
                         Endpoint destination) {
        Route withDestination(Endpoint local, Endpoint remote) {
            return new Route(arrivedAt, source, proxy, local, remote);
        }

        String destinationText() {
            return destination == null ? "destination(connecting…)" : "destination(" + destination + ")";
        }
    }

    /** A handshake in progress, keyed by the opening SYN's direction. */
    private record Handshake(Instant synAt, boolean synAckSeen) {
    }

    private record FlowKey(Endpoint client, Endpoint server) {
    }

    private final System.Logger log;
    private final PacketTap tap;
    private final Map<ConnectionId, Route> routes = new ConcurrentHashMap<>();
    private final Map<FlowKey, Handshake> handshakes = new ConcurrentHashMap<>();
    private final Object captureLock = new Object();
    private PacketTap.Capture capture;
    private PacketTap.Scope scope;
    private volatile PacketTap.Scope labels;
    /** True while real packets are captured; otherwise the tcp lines are read from the sockets. */
    private volatile boolean packets;

    public NetworkLog(PacketTap tap) {
        this(tap, System.getLogger(LOGGER));
    }

    NetworkLog(PacketTap tap, System.Logger log) {
        this.tap = Objects.requireNonNull(tap, "tap");
        this.log = Objects.requireNonNull(log, "log");
    }

    // ------------------------------------------------------------------ relay status: start / stop capture

    /** Follows the proxy: captures TCP segments while it runs, for its listen port and destination. */
    public void onStatus(ProxyStatus status) {
        boolean running = status.state() == ProxyState.RUNNING && status.listen().isPresent()
                && status.destination().isPresent();
        PacketTap.Scope wanted = running
                ? new PacketTap.Scope(status.listen().get().port().value(), status.destination().get()) : null;
        synchronized (captureLock) {
            if (Objects.equals(wanted, scope)) {
                return;
            }
            if (capture != null) {
                capture.close();
                capture = null;
            }
            scope = wanted;
            labels = wanted;
            packets = false;
            handshakes.clear();
            if (wanted == null) {
                return;
            }
            try {
                capture = tap.open(wanted, this::segment);
                packets = true;
                log.log(System.Logger.Level.INFO, "tcp  packet capture on: every SYN, SYN-ACK, ACK, FIN and RST");
            } catch (IOException | RuntimeException e) {
                log.log(System.Logger.Level.INFO, "tcp  packet capture off (" + e.getMessage()
                        + "); handshake, FIN and RST lines come from the relay's sockets");
            }
        }
    }

    // ------------------------------------------------------------------ TCP segments (packet capture)

    /** One captured TCP control segment. */
    public void segment(TcpSegment segment) {
        String line = describe(segment);
        if (line != null) {
            log.log(System.Logger.Level.INFO, line);
        }
    }

    private String describe(TcpSegment s) {
        boolean syn = s.has(TcpFlag.SYN);
        boolean ack = s.has(TcpFlag.ACK);
        boolean ending = s.has(TcpFlag.FIN) || s.has(TcpFlag.RST);
        String route = tcp(s.flagText(), label(s.from(), s.to()) + " → " + label(s.to(), s.from()));
        if (syn && !ack) {
            if (handshakes.size() >= MAX_PENDING_HANDSHAKES) {
                handshakes.clear(); // half-open flood: forget rather than grow
            }
            handshakes.put(new FlowKey(s.from(), s.to()), new Handshake(s.capturedAt(), false));
            return route;
        }
        if (syn) {
            handshakes.computeIfPresent(new FlowKey(s.to(), s.from()), (k, h) -> new Handshake(h.synAt(), true));
            return route;
        }
        if (ending) {
            handshakes.remove(new FlowKey(s.from(), s.to()));
            return route;
        }
        if (ack && s.payloadBytes() == 0) {
            FlowKey key = new FlowKey(s.from(), s.to());
            Handshake h = handshakes.get(key);
            if (h != null && h.synAckSeen()) {
                handshakes.remove(key);
                return route + " · handshake complete in " + millis(Duration.between(h.synAt(), s.capturedAt()));
            }
        }
        return null; // other pure ACKs: too many to be useful
    }

    /** Names an end by its role, judged from the scope: the listening port is the proxy, and so on. */
    private String label(Endpoint end, Endpoint other) {
        PacketTap.Scope current = labels;
        if (current == null) {
            return end.toString();
        }
        if (end.equals(current.destination())) {
            return "destination(" + end + ")";
        }
        if (end.port().value() == current.listenPort() && !other.equals(current.destination())) {
            return "proxy(" + end + ")";
        }
        if (other.equals(current.destination())) {
            return "proxy(" + end + ")";
        }
        return "source(" + end + ")";
    }

    // ------------------------------------------------------------------ relay events

    @Override
    public void publish(TrafficEvent event) {
        switch (event) {
            case TrafficEvent.ConnectionOpened opened -> opened(opened.timestamp(), opened.link());
            case TrafficEvent.ConnectionClosed closed -> closed(closed);
            case TrafficEvent.ConnectionFailed failed -> failed(failed);
            case TrafficEvent.DataTransferred data -> data(data);
            case TrafficEvent.StreamEnded ended -> ended(ended);
            case TrafficEvent.Notice notice -> { }
        }
    }

    private void opened(Instant at, Link link) {
        if (link.side() == Side.SOURCE) {
            routes.put(link.id(), new Route(at, link.remote(), link.local(), null, null));
            if (!packets) {
                log.log(System.Logger.Level.INFO, tcp("handshake", "source(" + link.remote() + ") → proxy("
                        + link.local() + ") · SYN, SYN-ACK, ACK (accepted)"));
            }
            return;
        }
        Route route = routes.computeIfPresent(link.id(), (id, r) -> r.withDestination(link.local(), link.remote()));
        if (route != null) {
            if (!packets) {
                log.log(System.Logger.Level.INFO, tcp("handshake", "proxy(" + link.local() + ") → destination("
                        + link.remote() + ") · SYN, SYN-ACK, ACK in " + millis(Duration.between(route.arrivedAt(), at))));
            }
            log.log(System.Logger.Level.INFO, link.id() + " opened  source(" + route.source() + ") → proxy("
                    + route.proxy() + ") → " + route.destinationText());
        }
    }

    private void failed(TrafficEvent.ConnectionFailed failed) {
        String id = failed.connectionId().map(ConnectionId::toString).orElse("--");
        Route route = failed.connectionId().map(routes::get).orElse(null);
        if (!packets) {
            socketFailure(failed, route);
        }
        String where;
        if (failed.stage() == FailureStage.CONNECT && route != null) {
            where = "source(" + route.source() + ") → proxy(" + route.proxy() + ") ✕ destination("
                    + failed.remote().map(Object::toString).orElse("?") + ")";
        } else {
            where = failed.stage().name().toLowerCase(Locale.ROOT) + " "
                    + failed.remote().map(r -> peer(failed.side()) + "(" + r + ")").orElse("");
        }
        log.log(System.Logger.Level.INFO, id + " failed  " + where.strip() + ": " + failed.message());
    }

    /** What a socket error says about the wire: a refused connect or a reset is an RST, a timeout an unanswered SYN. */
    private void socketFailure(TrafficEvent.ConnectionFailed failed, Route route) {
        String message = failed.message().toLowerCase(Locale.ROOT);
        String remote = failed.remote().map(r -> peer(failed.side()) + "(" + r + ")").orElse(peer(failed.side()));
        Endpoint local = route == null ? null : failed.side() == Side.SOURCE ? route.proxy() : route.outbound();
        String proxy = local == null ? "proxy" : "proxy(" + local + ")";
        if (failed.stage() == FailureStage.CONNECT && message.contains("refused")) {
            log.log(System.Logger.Level.INFO, tcp("RST", remote + " → proxy · answered our SYN (refused)"));
        } else if (failed.stage() == FailureStage.CONNECT && message.contains("timed out")) {
            log.log(System.Logger.Level.INFO, tcp("SYN", "proxy → " + remote + " · no answer (timed out)"));
        } else if (message.contains("reset") || message.contains("aborted")) {
            log.log(System.Logger.Level.INFO, tcp("RST", remote + " → " + proxy));
        }
    }

    private void closed(TrafficEvent.ConnectionClosed closed) {
        if (closed.link().side() != Side.SOURCE) {
            return; // one line per connection: the source leg has the client's totals
        }
        routes.remove(closed.link().id());
        log.log(System.Logger.Level.INFO, closed.link().id() + " closed " + by(closed.reason()) + " after "
                + seconds(closed.duration()) + " · " + bytes(closed.bytesIn()) + " in / " + bytes(closed.bytesOut())
                + " out");
    }

    private void data(TrafficEvent.DataTransferred data) {
        if (!log.isLoggable(System.Logger.Level.DEBUG)) {
            return;
        }
        Link link = data.link();
        Route route = routes.get(link.id());
        if (data.direction() == Direction.INBOUND) {
            log.log(System.Logger.Level.DEBUG, link.id() + " event: " + flow(link.side(), route) + " "
                    + bytes(data.byteCount()));
        } else if (data.origin() == DataOrigin.INJECTED) {
            log.log(System.Logger.Level.DEBUG, link.id() + " event: typed · proxy → " + peer(link.side()) + "("
                    + link.remote() + ") " + bytes(data.byteCount()));
        }
        // relayed and edited outbound copies are not repeated: the inbound line and the hold line cover them
    }

    /** End of stream: the peer's FIN arrived (inbound) or the relay passed it on with a half-close (outbound). */
    private void ended(TrafficEvent.StreamEnded ended) {
        if (packets) {
            return; // the captured FIN says it already
        }
        Link link = ended.link();
        String remote = peer(link.side()) + "(" + link.remote() + ")";
        String proxy = "proxy(" + link.local() + ")";
        log.log(System.Logger.Level.INFO, tcp("FIN", ended.direction() == Direction.INBOUND
                ? remote + " → " + proxy : proxy + " → " + remote));
    }

    // ------------------------------------------------------------------ hold decisions

    @Override
    public void held(HeldMessage message) {
        hold("held", message, bytes(message.payload().size()));
    }

    @Override
    public void forwarded(HeldMessage message, Payload sent, boolean edited) {
        hold(edited ? "edited and forwarded" : "forwarded", message, edited
                ? bytes(message.payload().size()) + " → " + bytes(sent.size()) : bytes(sent.size()));
    }

    @Override
    public void dropped(HeldMessage message) {
        hold("dropped", message, bytes(message.payload().size()));
    }

    private void hold(String what, HeldMessage message, String size) {
        if (log.isLoggable(System.Logger.Level.DEBUG)) {
            Link link = message.from();
            log.log(System.Logger.Level.DEBUG, link.id() + " event: " + what + " " + message.id() + " · "
                    + flow(link.side(), routes.get(link.id())) + " " + size);
        }
    }

    // ------------------------------------------------------------------ formatting

    /** {@code source(a) → destination(b)} in the direction bytes received on {@code receivedOn} travel. */
    private static String flow(Side receivedOn, Route route) {
        if (route == null) {
            return peer(receivedOn) + " → " + peer(receivedOn == Side.SOURCE ? Side.DESTINATION : Side.SOURCE);
        }
        String source = "source(" + route.source() + ")";
        return receivedOn == Side.SOURCE ? source + " → " + route.destinationText()
                : route.destinationText() + " → " + source;
    }

    /** {@code tcp  SYN-ACK    a → b}: the flags first, in a column, so a handshake reads top to bottom. */
    private static String tcp(String flags, String route) {
        return String.format(Locale.ROOT, "tcp  %-9s  %s", flags, route);
    }

    private static String peer(Side side) {
        return side == Side.SOURCE ? "source" : "destination";
    }

    private static String by(String reason) {
        String r = reason.toLowerCase(Locale.ROOT);
        if (r.startsWith("client closed")) {
            return "by source";
        }
        if (r.startsWith("destination closed")) {
            return "by destination";
        }
        return "(" + reason + ")";
    }

    static String bytes(long count) {
        if (count < 1024) {
            return count + " B";
        }
        if (count < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", count / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", count / (1024.0 * 1024));
    }

    private static String seconds(Duration duration) {
        return String.format(Locale.ROOT, "%.1f s", duration.toMillis() / 1000.0);
    }

    private static String millis(Duration duration) {
        return String.format(Locale.ROOT, "%.1f ms", duration.toNanos() / 1_000_000.0);
    }
}
