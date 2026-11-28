package io.github.mralireza82.wirelens.adapter.gui.javafx.view;

import io.github.mralireza82.wirelens.presentation.traffic.state.TrafficScreenDependencies;
import io.github.mralireza82.wirelens.adapter.gui.javafx.viewmodel.MainViewModel;
import io.github.mralireza82.wirelens.inspection.application.port.out.CaptureExporter;
import io.github.mralireza82.wirelens.inspection.application.port.out.CaptureImporter;
import io.github.mralireza82.wirelens.inspection.application.statistics.TrafficStatistics;
import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.presentation.layout.Arrangement;
import io.github.mralireza82.wirelens.presentation.layout.WindowSizeClass;
import io.github.mralireza82.wirelens.presentation.traffic.layout.TrafficScreenLayout;
import io.github.mralireza82.wirelens.presentation.traffic.settings.SettingsRepository;
import io.github.mralireza82.wirelens.presentation.traffic.settings.UserSettings;
import io.github.mralireza82.wirelens.relay.application.event.CompositeEventSink;
import io.github.mralireza82.wirelens.relay.application.intercept.HoldService;
import io.github.mralireza82.wirelens.relay.application.proxy.ProxyService;
import io.github.mralireza82.wirelens.relay.domain.traffic.TrafficEvent;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/**
 * The JavaFX adapter's contract with the presentation layer: for a window of a given size it must draw exactly the
 * {@link TrafficScreenLayout} the presentation layer chose, measured on real, laid-out nodes (position and size).
 * A second GUI adapter (Compose) gets the same test cases, which is how every GUI looks the same at the same size.
 *
 * <p>Needs a display; on a headless machine (CI without xvfb) the tests are skipped instead of failing.
 */
class LayoutContractTest {
    private static boolean toolkit;

    @BeforeAll
    static void startToolkit() throws Exception {
        CompletableFuture<Boolean> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(true));
            toolkit = started.get(10, TimeUnit.SECONDS);
        } catch (IllegalStateException alreadyRunning) {
            toolkit = true;
        } catch (RuntimeException | java.util.concurrent.TimeoutException noDisplay) {
            toolkit = false;
        }
        if (toolkit) {
            Platform.setImplicitExit(false);
        }
    }

    @AfterAll
    static void stopToolkit() {
        if (toolkit) {
            Platform.exit();
        }
    }

    @ParameterizedTest(name = "{0}x{1}")
    @CsvSource({"1440, 900", "1300, 420", "760, 900", "780, 400", "420, 800", "360, 640"})
    void drawsWhatThePresentationLayerChose(double width, double height) throws Exception {
        assumeThat(toolkit).as("JavaFX needs a display").isTrue();
        TrafficScreenLayout expected = TrafficScreenLayout.forSize(WindowSizeClass.of(width, height));
        CompletableFuture<Void> checked = new CompletableFuture<>();
        Platform.runLater(() -> {
            Stage stage = new Stage();
            try {
                MainView view = new MainView(model(), () -> stage);
                stage.setScene(new Scene(view, width, height));
                stage.show();
                view.applyCss();
                view.layout();
                verify(view, expected, width);
                checked.complete(null);
            } catch (Throwable failure) {
                checked.completeExceptionally(failure);
            } finally {
                stage.hide();
            }
        });
        checked.get(20, TimeUnit.SECONDS);
    }

    private static void verify(MainView view, TrafficScreenLayout expected, double width) {
        assertThat(view.currentLayout().get()).isEqualTo(expected);
        TrafficPanelView source = view.sourcePanel();
        TrafficPanelView destination = view.destinationPanel();
        Node center = ((javafx.scene.layout.BorderPane) view.getChildren().getFirst()).getCenter();
        switch (expected.panels()) {
            case ONE_AT_A_TIME -> {
                assertThat(center).isInstanceOf(TabPane.class);
                assertThat(((TabPane) center).getTabs()).hasSize(2);
                Bounds shown = bounds(source);
                assertThat(shown.getWidth()).as("the visible panel uses the full width").isGreaterThan(width * 0.9);
            }
            case SIDE_BY_SIDE, STACKED -> {
                assertThat(center).isInstanceOf(SplitPane.class);
                SplitPane split = (SplitPane) center;
                Bounds a = bounds(source);
                Bounds b = bounds(destination);
                if (expected.panels() == Arrangement.SIDE_BY_SIDE) {
                    assertThat(split.getOrientation()).isEqualTo(Orientation.HORIZONTAL);
                    assertThat(a.getMaxX()).as("source left of destination").isLessThanOrEqualTo(b.getMinX() + 1);
                    assertThat(a.getWidth()).isGreaterThanOrEqualTo(expected.panelSplit().firstMinDp() - 1);
                    assertThat(a.getWidth() / (a.getWidth() + b.getWidth()))
                            .isCloseTo(expected.panelSplit().firstFraction(), org.assertj.core.data.Offset.offset(0.05));
                } else {
                    assertThat(split.getOrientation()).isEqualTo(Orientation.VERTICAL);
                    assertThat(a.getMaxY()).as("source above destination").isLessThanOrEqualTo(b.getMinY() + 1);
                    assertThat(a.getWidth()).isGreaterThan(width * 0.9);
                }
            }
        }
        SplitPane body = source.body();
        assertThat(body.getOrientation()).isEqualTo(expected.listAndInspector() == Arrangement.SIDE_BY_SIDE
                ? Orientation.HORIZONTAL : Orientation.VERTICAL);
    }

    private static Bounds bounds(Node node) {
        return node.localToScene(node.getLayoutBounds());
    }

    private static MainViewModel model() {
        CompositeEventSink events = new CompositeEventSink();
        Clock clock = Clock.systemUTC();
        ProxyService proxy = new ProxyService((configuration, sink) -> {
            throw new UnsupportedOperationException("not started in this test");
        }, events, clock);
        HoldService hold = new HoldService(event -> { }, (target, payload, timeout) -> Payload.empty(), clock);
        CaptureExporter exporter = new CaptureExporter() {
            @Override
            public void export(List<? extends TrafficEvent> list, Path target) {
            }

            @Override
            public String displayName() {
                return "test";
            }

            @Override
            public String fileExtension() {
                return "t";
            }
        };
        CaptureImporter importer = new CaptureImporter() {
            @Override
            public List<TrafficEvent> load(Path source) {
                return List.of();
            }

            @Override
            public String displayName() {
                return "test";
            }

            @Override
            public String fileExtension() {
                return "t";
            }
        };
        SettingsRepository settings = new SettingsRepository() {
            @Override
            public UserSettings load() {
                return UserSettings.DEFAULTS;
            }

            @Override
            public void save(UserSettings value) {
            }
        };
        return new MainViewModel(new TrafficScreenDependencies(proxy, proxy, hold, new TrafficStatistics(clock), events,
                List.of(exporter), importer, (payload, target) -> { }, settings, clock),
                Runnable::run, Runnable::run, (message, error) -> { });
    }
}
