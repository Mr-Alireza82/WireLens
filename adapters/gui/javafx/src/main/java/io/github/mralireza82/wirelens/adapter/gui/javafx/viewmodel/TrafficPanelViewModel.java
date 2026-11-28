package io.github.mralireza82.wirelens.adapter.gui.javafx.viewmodel;

import io.github.mralireza82.wirelens.adapter.gui.javafx.bind.FxState;
import io.github.mralireza82.wirelens.inspection.application.render.RenderSettings;
import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.kernel.id.ConnectionId;
import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.presentation.traffic.state.ComposerMode;
import io.github.mralireza82.wirelens.presentation.traffic.state.ConnectionSummary;
import io.github.mralireza82.wirelens.presentation.traffic.state.SortOrder;
import io.github.mralireza82.wirelens.presentation.traffic.state.TrafficEntry;
import io.github.mralireza82.wirelens.presentation.traffic.state.TrafficPanelModel;
import io.github.mralireza82.wirelens.relay.domain.intercept.HeldMessage;
import io.github.mralireza82.wirelens.relay.domain.intercept.HoldId;
import io.github.mralireza82.wirelens.relay.domain.traffic.EventKind;
import io.github.mralireza82.wirelens.relay.domain.traffic.Side;
import io.github.mralireza82.wirelens.relay.domain.traffic.TrafficEvent;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyLongProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.ObservableList;
import javafx.collections.ObservableSet;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * JavaFX face of a {@link TrafficPanelModel}. Holds no state or rules of its own: every property mirrors the
 * presentation model, every command delegates to it. That keeps the behaviour testable in plain Java and lets a
 * Compose adapter reuse the same model.
 */
public final class TrafficPanelViewModel {
    private final TrafficPanelModel model;
    private final FxEndpointInput endpoint;
    private final ObservableList<TrafficEntry> entries;
    private final ObservableList<TrafficEntry> displayed;
    private final ObjectProperty<SortOrder> sortOrder;
    private final ObjectProperty<ConnectionSummary> target;
    private final BooleanProperty holding;
    private final ObservableList<HeldMessage> held;
    private final ObjectProperty<HeldMessage> selectedHeld;
    private final ObjectProperty<RenderSettings> settings;
    private final StringProperty query;
    private final ObjectProperty<Set<EventKind>> kinds;
    private final BooleanProperty paused;
    private final ReadOnlyLongProperty skippedWhilePaused;
    private final BooleanProperty followLatest;
    private final ObjectProperty<TrafficEntry> selected;
    private final StringProperty composerInput;
    private final ObjectProperty<ComposerMode> composerMode;
    private final ReadOnlyStringProperty composerError;
    private final ReadOnlyObjectProperty<Optional<ConnectionId>> composerTarget;
    private final ReadOnlyBooleanProperty canSend;
    private final ObservableSet<ConnectionId> openConnections;

    TrafficPanelViewModel(TrafficPanelModel model, ObservableSet<ConnectionId> openConnections) {
        this.model = model;
        this.openConnections = openConnections;
        endpoint = new FxEndpointInput(model.endpoint());
        entries = FxState.list(model.entries());
        displayed = FxState.list(model.displayedEntries());
        sortOrder = FxState.twoWay(model.sortOrder());
        target = FxState.twoWay(model.target());
        holding = FxState.twoWayBoolean(model.holding());
        held = FxState.list(model.held());
        selectedHeld = FxState.twoWay(model.selectedHeld());
        settings = FxState.twoWay(model.settings());
        query = FxState.twoWayString(model.query());
        kinds = FxState.twoWay(model.kinds());
        paused = FxState.twoWayBoolean(model.paused());
        skippedWhilePaused = FxState.longValue(model.skippedWhilePaused());
        followLatest = FxState.twoWayBoolean(model.followLatest());
        selected = FxState.twoWay(model.selected());
        composerInput = FxState.twoWayString(model.composerInput());
        composerMode = FxState.twoWay(model.composerMode());
        composerError = FxState.string(model.composerError());
        composerTarget = FxState.object(model.composerTarget());
        canSend = FxState.bool(model.canSend());
    }

    /** The toolkit-neutral model behind this face. */
    public TrafficPanelModel model() {
        return model;
    }

    public void clear() {
        model.clear();
    }

    public void togglePause() {
        model.togglePause();
    }

    public void focusConnection(ConnectionId id) {
        model.focusConnection(id);
    }

    public void send() {
        model.send();
    }

    public void disconnectSelected() {
        model.disconnectSelected();
    }

    public void disconnectTarget() {
        model.disconnectTarget();
    }

    public void forwardHeld(HoldId id) {
        model.forwardHeld(id);
    }

    public void forwardEdited(HoldId id, Payload replacement) {
        model.forwardEdited(id, replacement);
    }

    public void dropHeld(HoldId id) {
        model.dropHeld(id);
    }

    public void forwardAllHeld() {
        model.forwardAllHeld();
    }

    public void dropAllHeld() {
        model.dropAllHeld();
    }

    public void sendCopy(HoldId id, Payload bytes, Endpoint to) {
        model.sendCopy(id, bytes, to);
    }

    public Optional<Endpoint> endpointOfDestination() {
        return model.endpointOfDestination();
    }

    public byte[] parseInput(String input, ComposerMode mode) {
        return model.parseInput(input, mode);
    }

    public long retainedBytes() {
        return model.retainedBytes();
    }

    public Side side() {
        return model.side();
    }

    public FxEndpointInput endpoint() {
        return endpoint;
    }

    public ObservableList<TrafficEntry> entries() {
        return entries;
    }

    /** The entries that pass the filter (as shown, in the chosen order). */
    public ObservableList<TrafficEntry> visibleEntries() {
        return displayed;
    }

    public ObservableList<TrafficEntry> displayedEntries() {
        return displayed;
    }

    public ObjectProperty<SortOrder> sortOrder() {
        return sortOrder;
    }

    public ObjectProperty<ConnectionSummary> target() {
        return target;
    }

    public BooleanProperty holding() {
        return holding;
    }

    public ObservableList<HeldMessage> held() {
        return held;
    }

    public ObjectProperty<HeldMessage> selectedHeld() {
        return selectedHeld;
    }

    public ObjectProperty<RenderSettings> settings() {
        return settings;
    }

    public StringProperty query() {
        return query;
    }

    public ObjectProperty<Set<EventKind>> kinds() {
        return kinds;
    }

    public BooleanProperty paused() {
        return paused;
    }

    public ReadOnlyLongProperty skippedWhilePaused() {
        return skippedWhilePaused;
    }

    public BooleanProperty followLatest() {
        return followLatest;
    }

    public ObjectProperty<TrafficEntry> selected() {
        return selected;
    }

    public StringProperty composerInput() {
        return composerInput;
    }

    public ObjectProperty<ComposerMode> composerMode() {
        return composerMode;
    }

    public ReadOnlyStringProperty composerError() {
        return composerError;
    }

    public ReadOnlyObjectProperty<Optional<ConnectionId>> composerTarget() {
        return composerTarget;
    }

    public ReadOnlyBooleanProperty canSend() {
        return canSend;
    }

    public ObservableSet<ConnectionId> openConnections() {
        return openConnections;
    }

    public List<TrafficEvent> events() {
        return model.events();
    }

    public List<TrafficEvent> visibleEvents() {
        return model.visibleEvents();
    }
}
