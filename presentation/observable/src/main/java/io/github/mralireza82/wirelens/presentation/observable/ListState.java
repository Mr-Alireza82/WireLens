package io.github.mralireza82.wirelens.presentation.observable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** A list a view model owns; every change is reported as a {@link ListChange}. */
public final class ListState<T> {
    private final List<T> items = new ArrayList<>();
    private final List<T> readOnly = Collections.unmodifiableList(items);
    private final Listeners<ListChange<T>> listeners = new Listeners<>();

    public static <T> ListState<T> create() {
        return new ListState<>();
    }

    /** A live, read-only view of the current items. */
    public List<T> items() {
        return readOnly;
    }

    public int size() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public T get(int index) {
        return items.get(index);
    }

    public int indexOf(T item) {
        return items.indexOf(item);
    }

    public void add(T item) {
        addAll(List.of(item));
    }

    public void addAll(Collection<? extends T> added) {
        addAll(items.size(), added);
    }

    /** Inserts {@code added} so that its first item ends up at {@code index}. */
    public void addAll(int index, Collection<? extends T> added) {
        Objects.checkIndex(index, items.size() + 1);
        if (added.isEmpty()) {
            return;
        }
        List<T> copy = List.copyOf(added);
        items.addAll(index, copy);
        listeners.fire(new ListChange.Added<>(index, copy));
    }

    /** Removes {@code count} items starting at {@code index}. */
    public void remove(int index, int count) {
        Objects.checkFromIndexSize(index, count, items.size());
        if (count == 0) {
            return;
        }
        items.subList(index, index + count).clear();
        listeners.fire(new ListChange.Removed<>(index, count));
    }

    public boolean remove(T item) {
        int index = items.indexOf(item);
        if (index < 0) {
            return false;
        }
        remove(index, 1);
        return true;
    }

    public void set(int index, T item) {
        items.set(index, item);
        listeners.fire(new ListChange.Replaced<>(index, item));
    }

    public void setAll(Collection<? extends T> all) {
        items.clear();
        items.addAll(all);
        listeners.fire(new ListChange.Reset<>(List.copyOf(all)));
    }

    public void clear() {
        if (!items.isEmpty()) {
            setAll(List.of());
        }
    }

    public Subscription subscribe(Consumer<? super ListChange<T>> listener) {
        return listeners.add(Objects.requireNonNull(listener, "listener"));
    }
}
