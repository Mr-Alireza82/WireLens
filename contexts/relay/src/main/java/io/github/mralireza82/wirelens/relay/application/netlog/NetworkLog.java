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
 * tcp  source(10.0.0.5:51234) → proxy(10.0.0.2:9000)  SYN
 * tcp  proxy(10.0.0.2:9000) → source(10.0.0.5:51234)  SYN-ACK
 * tcp  source(10.0.0.5:51234) → proxy(10.0.0.2:9000)  ACK · handshake complete in 0.4 ms
 * #3 opened  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) → destination(10.0.0.9:8583)
 * #3 event: source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B
 * #3 event: held H2 · source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B
 * #3 closed by source after 2.1 s · 480 B in / 512 B out
 * </pre>
 *
 * Connections, failures and TCP segments are INFO; data events and hold decisions are FINE (DEBUG), so the
 * normal log file stays small while the debug console shows everything. Payload bytes are never logged.
 *
 * <p>Thread safety: called from relay threads, the capture thread and the UI; all state is in concurrent maps.
 */
public final class NetworkLog implements TrafficEventSink, HoldListener {
    public static final String LOGGER = "io.github.mralireza82.wirelens.network";
    private static final int MAX_PENDING_HANDSHAKES = 10_000;

    /** The three ends of one relayed connection, filled in as its legs open. */
    private record Route(Endpoint source, Endpoint proxy, Endpoint destination) {
        Route withDestination(Endpoint endpoint) {
            return new Route(source, proxy, endpoint);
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
            handshakes.clear();
            if (wanted == null) {
                return;
            }
            try {
                capture = tap.open(wanted, this::segment);
            } catch (IOException | RuntimeException e) {
                log.log(System.Logger.Level.INFO, "tcp  handshakes are not shown: " + e.getMessage());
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
        String route = "tcp  " + label(s.from(), s.to()) + " → " + label(s.to(), s.from()) + "  " + s.flagText();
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
            case TrafficEvent.ConnectionOpened opened -> opened(opened.link());
            case TrafficEvent.ConnectionClosed closed -> closed(closed);
            case TrafficEvent.ConnectionFailed failed -> failed(failed);
            case TrafficEvent.DataTransferred data -> data(data);
            case TrafficEvent.StreamEnded ended -> ended(ended);
            case TrafficEvent.Notice notice -> { }
        }
    }

    private void opened(Link link) {
        if (link.side() == Side.SOURCE) {
            routes.put(link.id(), new Route(link.remote(), link.local(), null));
            return;
        }
        Route route = routes.computeIfPresent(link.id(), (id, r) -> r.withDestination(link.remote()));
        if (route != null) {
            log.log(System.Logger.Level.INFO, link.id() + " opened  source(" + route.source() + ") → proxy("
                    + route.proxy() + ") → " + route.destinationText());
        }
    }

    private void failed(TrafficEvent.ConnectionFailed failed) {
        String id = failed.connectionId().map(ConnectionId::toString).orElse("--");
        Route route = failed.connectionId().map(routes::get).orElse(null);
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

    private void ended(TrafficEvent.StreamEnded ended) {
        if (ended.direction() == Direction.INBOUND && log.isLoggable(System.Logger.Level.DEBUG)) {
            Link link = ended.link();
            log.log(System.Logger.Level.DEBUG, link.id() + " event: " + peer(link.side()) + "(" + link.remote()
                    + ") finished sending (FIN)");
        }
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
