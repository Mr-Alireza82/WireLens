package io.github.mralireza82.wirelens.adapter.gui.javafx.viewmodel;

import io.github.mralireza82.wirelens.adapter.gui.javafx.bind.FxState;
import io.github.mralireza82.wirelens.inspection.application.port.out.CaptureExporter;
import io.github.mralireza82.wirelens.inspection.application.statistics.StatisticsSnapshot;
import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.kernel.id.ConnectionId;
import io.github.mralireza82.wirelens.presentation.traffic.state.ConnectionSummary;
import io.github.mralireza82.wirelens.presentation.traffic.state.Notifier;
import io.github.mralireza82.wirelens.presentation.traffic.state.TrafficScreenDependencies;
import io.github.mralireza82.wirelens.presentation.traffic.state.TrafficScreenModel;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyStatus;
import io.github.mralireza82.wirelens.relay.domain.traffic.TrafficEvent;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.collections.ObservableList;
import javafx.collections.ObservableSet;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * JavaFX face of the {@link TrafficScreenModel}: the window's state as JavaFX properties and lists, commands
 * delegated as they are. All rules live in the presentation model.
 */
public final class MainViewModel {
    public static final int THROUGHPUT_SAMPLES = TrafficScreenModel.THROUGHPUT_SAMPLES;

    private final TrafficScreenModel model;
    private final ObservableSet<ConnectionId> openConnections;
    private final TrafficPanelViewModel source;
    private final TrafficPanelViewModel destination;
    private final ReadOnlyObjectProperty<ProxyStatus> status;
    private final ReadOnlyObjectProperty<StatisticsSnapshot> statistics;
    private final ReadOnlyDoubleProperty upstreamRate;
    private final ReadOnlyDoubleProperty downstreamRate;
    private final ObservableList<Double> upstreamHistory;
    private final ObservableList<Double> downstreamHistory;
    private final ReadOnlyStringProperty uptime;
    private final BooleanProperty darkTheme;
    private final ReadOnlyBooleanProperty running;
    private final ReadOnlyBooleanProperty canStart;
    private final ReadOnlyBooleanProperty canApplyDestination;
    private final ObservableList<ConnectionSummary> activeConnections;

    public MainViewModel(TrafficScreenDependencies dependencies, Executor background, Executor ui,
                         Notifier notifier) {
        this(new TrafficScreenModel(dependencies, background, ui, notifier));
    }

    public MainViewModel(TrafficScreenModel model) {
        this.model = model;
        openConnections = FxState.set(model.openConnections());
        source = new TrafficPanelViewModel(model.source(), openConnections);
        destination = new TrafficPanelViewModel(model.destination(), openConnections);
        status = FxState.object(model.status());
        statistics = FxState.object(model.statistics());
        upstreamRate = FxState.doubleValue(model.upstreamRate());
        downstreamRate = FxState.doubleValue(model.downstreamRate());
        upstreamHistory = FxState.list(model.upstreamHistory());
        downstreamHistory = FxState.list(model.downstreamHistory());
        uptime = FxState.string(model.uptime());
        darkTheme = FxState.twoWayBoolean(model.darkTheme());
        running = FxState.bool(model.running());
        canStart = FxState.bool(model.canStart());
        canApplyDestination = FxState.bool(model.canApplyDestination());
        activeConnections = FxState.list(model.activeConnections());
    }

    /** The toolkit-neutral model behind this face. */
    public TrafficScreenModel model() {
        return model;
    }

    public void accept(List<TrafficEvent> batch) {
        model.accept(batch);
    }

    public void start() {
        model.start();
    }

    public void stop() {
        model.stop();
    }

    public void toggleRunning() {
        model.toggleRunning();
    }

    public void applyDestination() {
        model.applyDestination();
    }

    public void tick() {
        model.tick();
    }

    public void resetStatistics() {
        model.resetStatistics();
    }

    public void clearAll() {
        model.clearAll();
    }

    public void exportAll(CaptureExporter exporter, Path target) {
        model.exportAll(exporter, target);
    }

    public void exportPanel(TrafficPanelViewModel panel, CaptureExporter exporter, Path target) {
        model.exportPanel(panel.model(), exporter, target);
    }

    public void openCapture(Path file) {
        model.openCapture(file);
    }

    public void saveRawPayload(Payload payload, Path target) {
        model.saveRawPayload(payload, target);
    }

    public void saveSettings() {
        model.saveSettings();
    }

    public TrafficPanelViewModel source() {
        return source;
    }

    public TrafficPanelViewModel destination() {
        return destination;
    }

    public ReadOnlyObjectProperty<ProxyStatus> status() {
        return status;
    }

    public ReadOnlyObjectProperty<StatisticsSnapshot> statistics() {
        return statistics;
    }

    public ReadOnlyDoubleProperty upstreamRate() {
        return upstreamRate;
    }

    public ReadOnlyDoubleProperty downstreamRate() {
        return downstreamRate;
    }

    public ObservableList<Double> upstreamHistory() {
        return upstreamHistory;
    }

    public ObservableList<Double> downstreamHistory() {
        return downstreamHistory;
    }

    public ReadOnlyStringProperty uptime() {
        return uptime;
    }

    public BooleanProperty darkTheme() {
        return darkTheme;
    }

    public ReadOnlyBooleanProperty running() {
        return running;
    }

    public ReadOnlyBooleanProperty canStart() {
        return canStart;
    }

    public ReadOnlyBooleanProperty canApplyDestination() {
        return canApplyDestination;
    }

    public ObservableSet<ConnectionId> openConnections() {
        return openConnections;
    }

    public ObservableList<ConnectionSummary> activeConnections() {
        return activeConnections;
    }

    public Clock clock() {
        return model.clock();
    }

    public List<CaptureExporter> exporters() {
        return model.exporters();
    }

    public String importFormatName() {
        return model.importFormatName();
    }

    public String importExtension() {
        return model.importExtension();
    }
}
