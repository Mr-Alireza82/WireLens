package io.github.mralireza82.wirelens.adapter.gui.javafx.bind;

import io.github.mralireza82.wirelens.presentation.observable.ListChange;
import io.github.mralireza82.wirelens.presentation.observable.ListState;
import io.github.mralireza82.wirelens.presentation.observable.Observable;
import io.github.mralireza82.wirelens.presentation.observable.State;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.ReadOnlyLongProperty;
import javafx.beans.property.ReadOnlyLongWrapper;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.ObservableSet;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Bridges the toolkit-neutral state of the presentation layer to JavaFX properties and lists, so views keep using
 * ordinary JavaFX bindings ({@code bind}, {@code bindBidirectional}, {@code ListView}). Each bridge is created
 * once and lives as long as the view model; all updates happen on the FX thread, where the models live.
 *
 * <p>Two-way bridges ({@code State} in, writable property out) pass user edits back to the model; the model
 * ignores equal values, so the round trip stops after one step.
 */
public final class FxState {
    private FxState() {
    }

    public static <T> ObjectProperty<T> twoWay(State<T> state) {
        ObjectProperty<T> property = new SimpleObjectProperty<>(state.get());
        link(state, property);
        return property;
    }

    public static StringProperty twoWayString(State<String> state) {
        StringProperty property = new SimpleStringProperty(state.get());
        link(state, property);
        return property;
    }

    public static BooleanProperty twoWayBoolean(State<Boolean> state) {
        BooleanProperty property = new SimpleBooleanProperty(state.get());
        state.subscribe(property::set);
        property.addListener((obs, old, now) -> state.set(now));
        return property;
    }

    private static <T> void link(State<T> state, Property<T> property) {
        state.subscribe(property::setValue);
        property.addListener((obs, old, now) -> state.set(now));
    }

    public static <T> ReadOnlyObjectProperty<T> object(Observable<T> source) {
        ReadOnlyObjectWrapper<T> wrapper = new ReadOnlyObjectWrapper<>(source.get());
        source.subscribe(wrapper::set);
        return wrapper.getReadOnlyProperty();
    }

    public static ReadOnlyStringProperty string(Observable<String> source) {
        ReadOnlyStringWrapper wrapper = new ReadOnlyStringWrapper(source.get());
        source.subscribe(wrapper::set);
        return wrapper.getReadOnlyProperty();
    }

    public static ReadOnlyBooleanProperty bool(Observable<Boolean> source) {
        ReadOnlyBooleanWrapper wrapper = new ReadOnlyBooleanWrapper(source.get());
        source.subscribe(wrapper::set);
        return wrapper.getReadOnlyProperty();
    }

    public static ReadOnlyLongProperty longValue(Observable<Long> source) {
        ReadOnlyLongWrapper wrapper = new ReadOnlyLongWrapper(source.get());
        source.subscribe(wrapper::set);
        return wrapper.getReadOnlyProperty();
    }

    public static ReadOnlyDoubleProperty doubleValue(Observable<Double> source) {
        ReadOnlyDoubleWrapper wrapper = new ReadOnlyDoubleWrapper(source.get());
        source.subscribe(wrapper::set);
        return wrapper.getReadOnlyProperty();
    }

    /** A read-only JavaFX list that applies each model change as the same fine-grained change. */
    public static <T> ObservableList<T> list(ListState<T> source) {
        ObservableList<T> mirror = FXCollections.observableArrayList(source.items());
        Consumer<ListChange<T>> apply = change -> {
            switch (change) {
                case ListChange.Added<T> added -> mirror.addAll(added.index(), added.items());
                case ListChange.Removed<T> removed -> mirror.remove(removed.index(), removed.index() + removed.count());
                case ListChange.Replaced<T> replaced -> mirror.set(replaced.index(), replaced.item());
                case ListChange.Reset<T> reset -> mirror.setAll(reset.items());
            }
        };
        source.subscribe(apply);
        return FXCollections.unmodifiableObservableList(mirror);
    }

    /** A read-only JavaFX set that follows an immutable-set state by applying the difference. */
    public static <T> ObservableSet<T> set(Observable<Set<T>> source) {
        ObservableSet<T> mirror = FXCollections.observableSet(new HashSet<>(source.get()));
        source.subscribe(now -> {
            mirror.retainAll(now);
            mirror.addAll(now);
        });
        return FXCollections.unmodifiableObservableSet(mirror);
    }
}
