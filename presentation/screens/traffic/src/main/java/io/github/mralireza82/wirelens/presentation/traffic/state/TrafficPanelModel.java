package io.github.mralireza82.wirelens.presentation.traffic.state;

import io.github.mralireza82.wirelens.inspection.application.filter.TrafficFilter;
import io.github.mralireza82.wirelens.inspection.application.render.PayloadParser;
import io.github.mralireza82.wirelens.inspection.application.render.PayloadSyntaxException;
import io.github.mralireza82.wirelens.inspection.application.render.RenderSettings;
import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.kernel.id.ConnectionId;
import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.presentation.observable.ListState;
import io.github.mralireza82.wirelens.presentation.observable.Observable;
import io.github.mralireza82.wirelens.presentation.observable.State;
import io.github.mralireza82.wirelens.relay.application.port.in.ConnectionCommands;
import io.github.mralireza82.wirelens.relay.application.port.in.HoldCommands;
import io.github.mralireza82.wirelens.relay.domain.intercept.HeldMessage;
import io.github.mralireza82.wirelens.relay.domain.intercept.HoldId;
import io.github.mralireza82.wirelens.relay.domain.traffic.EventKind;
import io.github.mralireza82.wirelens.relay.domain.traffic.Side;
import io.github.mralireza82.wirelens.relay.domain.traffic.TrafficEvent;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * State and behaviour of one traffic panel (source or destination): the bounded event history, the view
 * settings (encoding, base, separator), filtering, sorting, pausing, selection, the target connection with its send
 * box, and hold mode for messages received on this side.
 *
 * <p>Plain Java: no GUI toolkit. Use it from one thread (the UI thread); slow work (sending bytes) runs on
 * {@code background} and reports back through {@code ui}. Both executors are injected, so tests run it directly.
 */
public final class TrafficPanelModel {
    private final Side side;
    private final int historyLimit;
    private final long byteLimit;
    private long retainedBytes;
    private final ConnectionCommands commands;
    private final HoldCommands hold;
    private final Observable<Set<ConnectionId>> openConnections;
    private final Executor background;
    private final Executor ui;
    private final Notifier notifier;
    private final PayloadParser parser = new PayloadParser();

    private final EndpointInput endpoint;
    private final ListState<TrafficEntry> entries = ListState.create();
    private final DisplayedEntries displayed = new DisplayedEntries();
    private final State<SortOrder> sortOrder = State.of(SortOrder.LIVE);
    private final State<ConnectionSummary> target = State.of(null);
    private final State<Boolean> holding = State.of(false);
    private final ListState<HeldMessage> held = ListState.create();
    private final State<HeldMessage> selectedHeld = State.of(null);
    private boolean syncingHold;
    private Supplier<Optional<Endpoint>> copyTarget = Optional::empty;
    private final State<RenderSettings> settings;
    private final State<String> query = State.of("");
    private final State<Set<EventKind>> kinds = State.of(Set.copyOf(EnumSet.allOf(EventKind.class)));
    private final State<Boolean> paused = State.of(false);
    private final State<Long> skippedWhilePaused = State.of(0L);
    private final State<Boolean> followLatest = State.of(true);
    private final State<TrafficEntry> selected = State.of(null);
    private final State<String> composerInput = State.of("");
    private final State<ComposerMode> composerMode = State.of(ComposerMode.NUMBERS);
    private final Observable<String> composerError;
    private final Observable<Optional<ConnectionId>> composerTarget;
    private final Observable<Boolean> canSend;
    private Predicate<TrafficEntry> filter = entry -> true;
    private long nextNumber = 1;

    /**
     * @param historyLimit    most entries kept; the oldest are dropped first
     * @param byteLimit       most payload bytes kept, so a flood of large chunks cannot exhaust memory
     * @param openConnections ids of the connections that are open right now (shared by both panels)
     */
    public TrafficPanelModel(Side side, EndpointInput endpoint, RenderSettings initialSettings, int historyLimit,
                             long byteLimit, ConnectionCommands commands, HoldCommands hold,
                             Observable<Set<ConnectionId>> openConnections, Executor background, Executor ui,
                             Notifier notifier) {
        this.side = Objects.requireNonNull(side, "side");
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.settings = State.of(Objects.requireNonNull(initialSettings, "initialSettings"));
        this.historyLimit = historyLimit;
        this.byteLimit = byteLimit;
        this.commands = commands;
        this.hold = Objects.requireNonNull(hold, "hold");
        this.openConnections = Objects.requireNonNull(openConnections, "openConnections");
        this.background = background;
        this.ui = ui;
        this.notifier = notifier;

        query.subscribe(now -> refilter());
        kinds.subscribe(now -> refilter());
        RenderSettings[] last = {initialSettings};
        settings.subscribe(now -> {
            if (last[0].encoding() != now.encoding()) {
                refilter(); // text search depends on the encoding
            }
            last[0] = now;
        });
        sortOrder.subscribe(now -> {
            displayed.rebuild(entries.items(), filter, now);
            followLatest.set(now == SortOrder.LIVE);
        });
        holding.subscribe(now -> {
            if (!syncingHold) {
                background.execute(() -> hold.setHolding(side, now));
            }
        });

        composerError = State.derived(this::validateComposer, composerInput, composerMode, settings);
        composerTarget = State.derived(() -> Optional.ofNullable(target.get())
                .map(ConnectionSummary::id)
                .filter(id -> openConnections.get().contains(id)), target, openConnections);
        canSend = State.derived(() -> composerTarget.get().isPresent()
                && !composerInput.get().isBlank() && composerError.get().isEmpty(), composerTarget, composerInput,
                composerError);
    }

    // ------------------------------------------------------------------ capture

    /** Adds the events of a batch that belong to this side, unless paused. */
    public void accept(List<TrafficEvent> batch) {
        List<TrafficEvent> mine = batch.stream().filter(event -> event.side() == side).toList();
        if (mine.isEmpty()) {
            return;
        }
        if (paused.get()) {
            skippedWhilePaused.update(skipped -> skipped + mine.size());
            return;
        }
        append(mine);
    }

    /** Adds events loaded from a file, even while paused. */
    public void importEvents(List<TrafficEvent> events) {
        append(events.stream().filter(event -> event.side() == side).toList());
    }

    private void append(List<TrafficEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        RenderSettings current = settings.get();
        List<TrafficEntry> added = new ArrayList<>(events.size());
        for (TrafficEvent event : events) {
            added.add(new TrafficEntry(nextNumber++, event, current));
            retainedBytes += event.byteCount();
        }
        // Drop the oldest entries (existing ones first, then the oldest of this batch) until both limits hold.
        int total = entries.size() + added.size();
        int dropExisting = 0;
        while (dropExisting < entries.size() && (total - dropExisting > historyLimit || retainedBytes > byteLimit)) {
            retainedBytes -= entries.get(dropExisting++).event().byteCount();
        }
        int dropAdded = 0;
        if (dropExisting == entries.size()) {
            while (dropAdded < added.size() - 1
                    && (added.size() - dropAdded > historyLimit || retainedBytes > byteLimit)) {
                retainedBytes -= added.get(dropAdded++).event().byteCount();
            }
        }
        List<TrafficEntry> dropped = List.copyOf(entries.items().subList(0, dropExisting));
        List<TrafficEntry> kept = added.subList(dropAdded, added.size());
        if (dropExisting == entries.size() && dropExisting > 0) {
            entries.setAll(kept);
        } else {
            entries.remove(0, dropExisting);
            entries.addAll(kept);
        }
        displayed.update(dropped, kept);
    }

    /** Payload bytes currently held by this panel. */
    public long retainedBytes() {
        return retainedBytes;
    }

    public void clear() {
        entries.clear();
        displayed.clear();
        retainedBytes = 0;
        skippedWhilePaused.set(0L);
        selected.set(null);
    }

    public void togglePause() {
        paused.set(!paused.get());
        if (!paused.get()) {
            skippedWhilePaused.set(0L);
        }
    }

    private void refilter() {
        TrafficFilter rule = new TrafficFilter(query.get(), kinds.get(), settings.get().encoding());
        filter = rule.isUnrestricted() ? entry -> true : entry -> rule.test(entry.event());
        displayed.rebuild(entries.items(), filter, sortOrder.get());
    }

    /** Shows only one connection by searching for its id. */
    public void focusConnection(ConnectionId id) {
        query.set(id.toString());
    }

    // ------------------------------------------------------------------ send box

    private String validateComposer() {
        String input = composerInput.get();
        if (input == null || input.isBlank()) {
            return "";
        }
        try {
            parseInput(input, composerMode.get());
            return "";
        } catch (PayloadSyntaxException e) {
            return e.getMessage();
        }
    }

    /** Sends the parsed bytes to this side's peer of the target connection. */
    public void send() {
        Optional<ConnectionId> to = composerTarget.get();
        if (!canSend.get() || to.isEmpty()) {
            return;
        }
        ConnectionId id = to.get();
        Payload payload = Payload.copyOf(parseInput(composerInput.get(), composerMode.get()));
        String peer = side == Side.SOURCE ? "client" : "destination";
        background.execute(() -> {
            try {
                commands.send(id, side, payload);
                ui.execute(() -> notifier.notify("Sent " + payload.size() + " bytes to the " + peer + " of " + id,
                        false));
            } catch (IOException e) {
                ui.execute(() -> notifier.notify("Could not send to " + id + ": " + e.getMessage(), true));
            }
        });
    }

    public void disconnectSelected() {
        Optional.ofNullable(selected.get()).flatMap(entry -> entry.event().connectionId())
                .ifPresent(id -> background.execute(() -> commands.disconnect(id)));
    }

    /** Closes the target connection (both legs). */
    public void disconnectTarget() {
        composerTarget.get().ifPresent(id -> background.execute(() -> commands.disconnect(id)));
    }

    // ------------------------------------------------------------------ hold mode

    /** Mirrors the hold service; called on the UI thread whenever it reports a change. */
    public void showHold(boolean holdingNow, List<HeldMessage> all) {
        syncingHold = true;
        try {
            holding.set(holdingNow);
        } finally {
            syncingHold = false;
        }
        List<HeldMessage> mine = all.stream().filter(m -> m.receivedOn() == side).toList();
        HeldMessage keep = selectedHeld.get();
        if (!mine.equals(held.items())) {
            held.setAll(mine);
        }
        if (keep == null || !mine.contains(keep)) {
            selectedHeld.set(mine.isEmpty() ? null : mine.getFirst());
        }
    }

    public void forwardHeld(HoldId id) {
        background.execute(() -> hold.forward(id));
    }

    public void forwardEdited(HoldId id, Payload replacement) {
        background.execute(() -> hold.forwardEdited(id, replacement));
    }

    public void dropHeld(HoldId id) {
        background.execute(() -> hold.drop(id));
    }

    public void forwardAllHeld() {
        background.execute(() -> hold.forwardAll(side));
    }

    public void dropAllHeld() {
        background.execute(() -> hold.dropAll(side));
    }

    /** Sends a copy of held bytes to another address and reports the reply. */
    public void sendCopy(HoldId id, Payload bytes, Endpoint to) {
        background.execute(() -> {
            try {
                Payload reply = hold.sendCopy(id, bytes, to);
                ui.execute(() -> notifier.notify("Sent " + bytes.size() + " bytes to " + to + ", reply "
                        + reply.size() + " bytes (shown in the panel)", false));
            } catch (IOException e) {
                ui.execute(() -> notifier.notify("Could not send to " + to + ": " + e.getMessage(), true));
            }
        });
    }

    /** Where "Send copy" points by default (the destination field); set by the screen model. */
    public void defaultCopyTarget(Supplier<Optional<Endpoint>> supplier) {
        copyTarget = Objects.requireNonNull(supplier, "supplier");
    }

    public Optional<Endpoint> endpointOfDestination() {
        return copyTarget.get();
    }

    /** Parses what the user typed in the send box or a dialog, with this panel's base and encoding. */
    public byte[] parseInput(String input, ComposerMode mode) {
        RenderSettings view = settings.get();
        return mode == ComposerMode.TEXT ? parser.parseText(input, view.encoding())
                : parser.parseNumbers(input, view.radix());
    }

    // ------------------------------------------------------------------ accessors

    public Side side() {
        return side;
    }

    public EndpointInput endpoint() {
        return endpoint;
    }

    /** Everything captured, oldest first (unfiltered). */
    public ListState<TrafficEntry> entries() {
        return entries;
    }

    /** What the list shows: the filtered entries in the chosen {@link #sortOrder()}. */
    public ListState<TrafficEntry> displayedEntries() {
        return displayed.list();
    }

    public State<SortOrder> sortOrder() {
        return sortOrder;
    }

    /** The connection the send box and Disconnect act on. Kept (shown as closed) after it closes. */
    public State<ConnectionSummary> target() {
        return target;
    }

    public State<Boolean> holding() {
        return holding;
    }

    public ListState<HeldMessage> held() {
        return held;
    }

    public State<HeldMessage> selectedHeld() {
        return selectedHeld;
    }

    public State<RenderSettings> settings() {
        return settings;
    }

    public State<String> query() {
        return query;
    }

    public State<Set<EventKind>> kinds() {
        return kinds;
    }

    public State<Boolean> paused() {
        return paused;
    }

    public Observable<Long> skippedWhilePaused() {
        return skippedWhilePaused.readOnly();
    }

    public State<Boolean> followLatest() {
        return followLatest;
    }

    public State<TrafficEntry> selected() {
        return selected;
    }

    public State<String> composerInput() {
        return composerInput;
    }

    public State<ComposerMode> composerMode() {
        return composerMode;
    }

    public Observable<String> composerError() {
        return composerError;
    }

    public Observable<Optional<ConnectionId>> composerTarget() {
        return composerTarget;
    }

    public Observable<Boolean> canSend() {
        return canSend;
    }

    public Observable<Set<ConnectionId>> openConnections() {
        return openConnections;
    }

    /** All events currently held (unfiltered), oldest first. */
    public List<TrafficEvent> events() {
        return entries.items().stream().map(TrafficEntry::event).toList();
    }

    /** Entries that pass the current filter, oldest first. */
    public List<TrafficEntry> visibleEntries() {
        return entries.items().stream().filter(filter).toList();
    }

    /** Events that pass the current filter, oldest first. */
    public List<TrafficEvent> visibleEvents() {
        return visibleEntries().stream().map(TrafficEntry::event).toList();
    }
}
