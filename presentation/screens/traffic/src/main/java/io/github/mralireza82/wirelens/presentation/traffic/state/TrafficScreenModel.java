package io.github.mralireza82.wirelens.presentation.traffic.state;

import io.github.mralireza82.wirelens.presentation.observable.ListState;
import io.github.mralireza82.wirelens.presentation.observable.Observable;
import io.github.mralireza82.wirelens.presentation.observable.State;
import io.github.mralireza82.wirelens.presentation.traffic.format.Formats;
import io.github.mralireza82.wirelens.inspection.application.port.out.CaptureExporter;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyState;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyStatus;
import io.github.mralireza82.wirelens.presentation.traffic.settings.UserSettings;
import io.github.mralireza82.wirelens.inspection.application.statistics.StatisticsSnapshot;
import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.kernel.id.ConnectionId;
import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.relay.domain.traffic.Side;
import io.github.mralireza82.wirelens.relay.domain.traffic.TrafficEvent;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * The traffic screen's state: relay status and controls, live statistics for the header, the two panels, and
 * app-wide commands (export, open, theme, reset). Plain Java; use it from one thread (the UI thread).
 */
public final class TrafficScreenModel {
    public static final int THROUGHPUT_SAMPLES = 120;
    /** Payload bytes each panel keeps (source and destination share most payloads, so this is not doubled). */
    public static final long PANEL_BYTE_LIMIT = 96L * 1024 * 1024;

    private final TrafficScreenDependencies dependencies;
    private final Executor background;
    private final Executor ui;
    private final Notifier notifier;

    private final State<Set<ConnectionId>> openConnections = State.of(Set.of());
    /** Open connections in id order, with their full route, for the header list and the target pickers. */
    private final ListState<ConnectionSummary> activeConnections = ListState.create();
    private final Map<ConnectionId, ConnectionSummary> connectionsById = new HashMap<>();
    private final TrafficPanelModel source;
    private final TrafficPanelModel destination;
    private final State<ProxyStatus> status;
    private final State<StatisticsSnapshot> statistics;
    private final State<Double> upstreamRate = State.of(0.0);
    private final State<Double> downstreamRate = State.of(0.0);
    private final ListState<Double> upstreamHistory = ListState.create();
    private final ListState<Double> downstreamHistory = ListState.create();
    private final State<String> uptime = State.of("--:--");
    private final State<Boolean> darkTheme;
    private final Observable<Boolean> running;
    private final Observable<Boolean> canStart;
    private final Observable<Boolean> canApplyDestination;
    private final Deque<StatisticsSnapshot> recent = new ArrayDeque<>();

    public TrafficScreenModel(TrafficScreenDependencies dependencies, Executor background, Executor ui, Notifier notifier) {
        this.dependencies = dependencies;
        this.background = background;
        this.ui = ui;
        this.notifier = notifier;
        UserSettings saved = dependencies.settings().load();

        source = new TrafficPanelModel(Side.SOURCE,
                new EndpointInput(saved.listenAddress(), saved.listenPort()), saved.sourceView(),
                saved.historyLimit(), PANEL_BYTE_LIMIT, dependencies.connections(), dependencies.hold(), openConnections,
                background, ui, notifier);
        destination = new TrafficPanelModel(Side.DESTINATION,
                new EndpointInput(saved.destinationAddress(), saved.destinationPort()), saved.destinationView(),
                saved.historyLimit(), PANEL_BYTE_LIMIT, dependencies.connections(), dependencies.hold(), openConnections,
                background, ui, notifier);
        darkTheme = State.of(saved.darkTheme());
        source.defaultCopyTarget(() -> destination.endpoint().endpoint());
        destination.defaultCopyTarget(() -> destination.endpoint().endpoint());

        status = State.of(dependencies.proxy().status());
        statistics = State.of(dependencies.statistics().snapshot());
        dependencies.proxy().onStatusChanged(newStatus -> ui.execute(() -> onStatus(newStatus)));
        dependencies.hold().onChange(() -> ui.execute(this::showHold));
        showHold();

        running = State.derived(() -> status.get().state() == ProxyState.RUNNING, status);
        canStart = State.derived(() -> status.get().state().canStart() && source.endpoint().valid().get()
                && destination.endpoint().valid().get(), status, source.endpoint().valid(),
                destination.endpoint().valid());
        canApplyDestination = State.derived(() -> destination.endpoint().endpoint()
                        .map(endpoint -> !status.get().destination().equals(Optional.of(endpoint))).orElse(false)
                        && status.get().state() == ProxyState.RUNNING,
                status, destination.endpoint().address(), destination.endpoint().port());
    }

    /** Feeds a batch of events (from the FX bridge) into both panels. */
    public void accept(List<TrafficEvent> batch) {
        for (TrafficEvent event : batch) {
            if (event instanceof TrafficEvent.ConnectionOpened opened) {
                opened(opened);
            } else if (event instanceof TrafficEvent.ConnectionClosed closed && closed.side() == Side.SOURCE) {
                closed(closed.link().id());
            }
        }
        source.accept(batch);
        destination.accept(batch);
    }

    private void opened(TrafficEvent.ConnectionOpened opened) {
        ConnectionId id = opened.link().id();
        if (opened.side() == Side.SOURCE) {
            ConnectionSummary summary = new ConnectionSummary(id, opened.link().remote(), opened.link().local(),
                    Optional.empty(), opened.timestamp(), true);
            connectionsById.put(id, summary);
            activeConnections.add(summary);
            openConnections.update(ids -> with(ids, id));
            for (TrafficPanelModel panel : List.of(source, destination)) {
                if (panel.target().get() == null) {
                    panel.target().set(summary); // first connection: nothing to choose from yet
                }
            }
        } else {
            ConnectionSummary known = connectionsById.get(id);
            if (known != null) {
                replace(known, known.withDestination(opened.link().remote()));
            }
        }
    }

    private static Set<ConnectionId> with(Set<ConnectionId> ids, ConnectionId id) {
        Set<ConnectionId> next = new LinkedHashSet<>(ids);
        next.add(id);
        return Set.copyOf(next);
    }

    private static Set<ConnectionId> without(Set<ConnectionId> ids, ConnectionId id) {
        Set<ConnectionId> next = new LinkedHashSet<>(ids);
        next.remove(id);
        return Set.copyOf(next);
    }

    private void closed(ConnectionId id) {
        openConnections.update(ids -> without(ids, id));
        ConnectionSummary known = connectionsById.remove(id);
        if (known != null) {
            activeConnections.remove(known);
            ConnectionSummary gone = known.closed();
            for (TrafficPanelModel panel : List.of(source, destination)) {
                if (panel.target().get() != null && panel.target().get().id().equals(id)) {
                    panel.target().set(gone); // stays visible, greyed, until the user picks another
                }
            }
        }
    }

    private void replace(ConnectionSummary old, ConnectionSummary updated) {
        connectionsById.put(updated.id(), updated);
        int index = activeConnections.indexOf(old);
        if (index >= 0) {
            activeConnections.set(index, updated);
        }
        for (TrafficPanelModel panel : List.of(source, destination)) {
            if (old.equals(panel.target().get())) {
                panel.target().set(updated);
            }
        }
    }

    private void showHold() {
        List<io.github.mralireza82.wirelens.relay.domain.intercept.HeldMessage> held = dependencies.hold().held();
        source.showHold(dependencies.hold().isHolding(Side.SOURCE), held);
        destination.showHold(dependencies.hold().isHolding(Side.DESTINATION), held);
    }

    private void onStatus(ProxyStatus newStatus) {
        status.set(newStatus);
        if (!newStatus.state().isActive()) {
            for (ConnectionId id : List.copyOf(openConnections.get())) {
                closed(id);
            }
            openConnections.set(Set.of());
        }
        if (newStatus.state() == ProxyState.FAILED) {
            notifier.notify("Could not start: " + newStatus.error().orElse("unknown error"), true);
        }
    }

    // ------------------------------------------------------------------ commands

    public void start() {
        Optional<Endpoint> listen = source.endpoint().endpoint();
        Optional<Endpoint> target = destination.endpoint().endpoint();
        if (!canStart.get() || listen.isEmpty() || target.isEmpty()) {
            return;
        }
        background.execute(() -> dependencies.proxy().start(listen.get(), target.get()));
        saveSettings();
    }

    public void stop() {
        background.execute(() -> dependencies.proxy().stop());
    }

    public void toggleRunning() {
        if (running.get()) {
            stop();
        } else {
            start();
        }
    }

    public void applyDestination() {
        destination.endpoint().endpoint().ifPresent(endpoint -> {
            background.execute(() -> dependencies.proxy().changeDestination(endpoint));
            saveSettings();
        });
    }

    /** Samples the statistics; called by the view a few times per second. */
    public void tick() {
        StatisticsSnapshot now = dependencies.statistics().snapshot();
        statistics.set(now);
        recent.addLast(now);
        while (recent.size() > 3) {
            recent.removeFirst();
        }
        StatisticsSnapshot earlier = recent.peekFirst();
        double up = now.upstreamRate(earlier);
        double down = now.downstreamRate(earlier);
        upstreamRate.set(up);
        downstreamRate.set(down);
        push(upstreamHistory, up);
        push(downstreamHistory, down);
        ProxyStatus current = status.get();
        uptime.set(current.state() == ProxyState.RUNNING
                ? Formats.duration(Duration.between(current.since(), dependencies.clock().instant())) : "--:--");
    }

    private static void push(ListState<Double> history, double value) {
        if (history.size() >= THROUGHPUT_SAMPLES) {
            history.remove(0, history.size() - THROUGHPUT_SAMPLES + 1);
        }
        history.add(value);
    }

    public void resetStatistics() {
        dependencies.statistics().resetTotals();
        recent.clear();
        upstreamHistory.clear();
        downstreamHistory.clear();
        tick();
    }

    public void clearAll() {
        source.clear();
        destination.clear();
    }

    /** Exports both panels, merged in time order. */
    public void exportAll(CaptureExporter exporter, Path target) {
        List<TrafficEvent> all = new ArrayList<>(source.events());
        all.addAll(destination.events());
        all.sort(Comparator.comparing(TrafficEvent::timestamp));
        export(exporter, all, target);
    }

    /** Exports what one panel currently shows. */
    public void exportPanel(TrafficPanelModel panel, CaptureExporter exporter, Path target) {
        export(exporter, panel.visibleEvents(), target);
    }

    private void export(CaptureExporter exporter, List<TrafficEvent> events, Path target) {
        background.execute(() -> {
            try {
                exporter.export(events, target);
                ui.execute(() -> notifier.notify("Exported " + Formats.count(events.size()) + " events to "
                        + target.getFileName(), false));
            } catch (IOException | RuntimeException e) {
                ui.execute(() -> notifier.notify("Export failed: " + e.getMessage(), true));
            }
        });
    }

    public void openCapture(Path file) {
        background.execute(() -> {
            try {
                List<TrafficEvent> events = dependencies.importer().load(file);
                ui.execute(() -> {
                    source.importEvents(events);
                    destination.importEvents(events);
                    notifier.notify("Loaded " + Formats.count(events.size()) + " events from " + file.getFileName(),
                            false);
                });
            } catch (IOException | RuntimeException e) {
                ui.execute(() -> notifier.notify("Could not open capture: " + e.getMessage(), true));
            }
        });
    }

    public void saveRawPayload(Payload payload, Path target) {
        background.execute(() -> {
            try {
                dependencies.payloadWriter().write(payload, target);
                ui.execute(() -> notifier.notify("Saved " + payload.size() + " raw bytes to " + target.getFileName(),
                        false));
            } catch (IOException e) {
                ui.execute(() -> notifier.notify("Could not save: " + e.getMessage(), true));
            }
        });
    }

    public void saveSettings() {
        UserSettings current = dependencies.settings().load()
                .withListen(source.endpoint().address().get(), source.endpoint().port().get())
                .withDestination(destination.endpoint().address().get(), destination.endpoint().port().get())
                .withViews(source.settings().get(), destination.settings().get())
                .withDarkTheme(darkTheme.get());
        background.execute(() -> dependencies.settings().save(current));
    }

    // ------------------------------------------------------------------ accessors

    public TrafficPanelModel source() {
        return source;
    }

    public TrafficPanelModel destination() {
        return destination;
    }

    public Observable<ProxyStatus> status() {
        return status.readOnly();
    }

    public Observable<StatisticsSnapshot> statistics() {
        return statistics;
    }

    public Observable<Double> upstreamRate() {
        return upstreamRate;
    }

    public Observable<Double> downstreamRate() {
        return downstreamRate;
    }

    public ListState<Double> upstreamHistory() {
        return upstreamHistory;
    }

    public ListState<Double> downstreamHistory() {
        return downstreamHistory;
    }

    public Observable<String> uptime() {
        return uptime;
    }

    public State<Boolean> darkTheme() {
        return darkTheme;
    }

    public Observable<Boolean> running() {
        return running;
    }

    public Observable<Boolean> canStart() {
        return canStart;
    }

    public Observable<Boolean> canApplyDestination() {
        return canApplyDestination;
    }

    public Observable<Set<ConnectionId>> openConnections() {
        return openConnections;
    }

    public ListState<ConnectionSummary> activeConnections() {
        return activeConnections;
    }

    public java.time.Clock clock() {
        return dependencies.clock();
    }

    public List<CaptureExporter> exporters() {
        return dependencies.exporters();
    }

    public String importFormatName() {
        return dependencies.importer().displayName();
    }

    public String importExtension() {
        return dependencies.importer().fileExtension();
    }
}
