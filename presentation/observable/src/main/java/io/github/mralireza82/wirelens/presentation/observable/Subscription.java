package io.github.mralireza82.wirelens.presentation.observable;

/** Stops a listener; calling it twice is harmless. */
@FunctionalInterface
public interface Subscription {
    void cancel();
}
