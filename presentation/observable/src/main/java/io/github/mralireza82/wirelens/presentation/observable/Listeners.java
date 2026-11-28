package io.github.mralireza82.wirelens.presentation.observable;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** The listener list shared by the state types; safe against listeners that unsubscribe while being called. */
final class Listeners<E> {
    private final List<Consumer<? super E>> listeners = new CopyOnWriteArrayList<>();

    Subscription add(Consumer<? super E> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    void fire(E event) {
        for (Consumer<? super E> listener : listeners) {
            listener.accept(event);
        }
    }

    boolean isEmpty() {
        return listeners.isEmpty();
    }
}
