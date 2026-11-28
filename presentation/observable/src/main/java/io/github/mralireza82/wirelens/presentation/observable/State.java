package io.github.mralireza82.wirelens.presentation.observable;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** A value a view model owns and changes; setting an equal value notifies nobody. */
public final class State<T> implements Observable<T> {
    private final Listeners<T> listeners = new Listeners<>();
    private T value;

    private State(T initial) {
        this.value = initial;
    }

    public static <T> State<T> of(T initial) {
        return new State<>(initial);
    }

    /**
     * A read-only value computed from others; recomputed whenever one of {@code dependencies} changes, and
     * notifying only when the result differs.
     */
    public static <T> Observable<T> derived(Supplier<T> compute, Observable<?>... dependencies) {
        State<T> result = new State<>(compute.get());
        for (Observable<?> dependency : dependencies) {
            dependency.subscribe(ignored -> result.set(compute.get()));
        }
        return result.readOnly();
    }

    @Override
    public T get() {
        return value;
    }

    public void set(T next) {
        if (Objects.equals(value, next)) {
            return;
        }
        value = next;
        listeners.fire(next);
    }

    public void update(UnaryOperator<T> change) {
        set(change.apply(value));
    }

    @Override
    public Subscription subscribe(Consumer<? super T> listener) {
        return listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** A view of this state without {@link #set}, for exposing from a view model. */
    public Observable<T> readOnly() {
        State<T> self = this;
        return new Observable<>() {
            @Override
            public T get() {
                return self.get();
            }

            @Override
            public Subscription subscribe(Consumer<? super T> listener) {
                return self.subscribe(listener);
            }
        };
    }
}
