package io.github.mralireza82.wirelens.presentation.observable;

import java.util.function.Consumer;

/**
 * A value that tells its listeners when it changes. Listeners are called synchronously, on the thread that made
 * the change, after the new value is in place; a view model is confined to one thread (the UI thread), so no
 * locking is needed.
 */
public interface Observable<T> {
    T get();

    /** Calls {@code listener} with the new value after every change (not immediately). */
    Subscription subscribe(Consumer<? super T> listener);
}
