/**
 * Observable state for view models without a GUI toolkit: {@link io.github.mralireza82.wirelens.presentation.observable.State}
 * (a value), {@link io.github.mralireza82.wirelens.presentation.observable.State#derived derived values} and
 * {@link io.github.mralireza82.wirelens.presentation.observable.ListState} (a list with fine-grained changes). Each GUI
 * adapter bridges these to its own binding system (JavaFX properties, Compose state).
 */
package io.github.mralireza82.wirelens.presentation.observable;
