package io.github.mralireza82.wirelens.presentation.observable;

import java.util.List;

/**
 * What happened to a {@link ListState}. Fine-grained on purpose: a UI list (JavaFX {@code ListView}, Compose
 * {@code LazyColumn}) keeps its scroll position and selection when it is told "3 rows added at the end" instead of
 * "here is a new list".
 */
public sealed interface ListChange<T> {
    record Added<T>(int index, List<T> items) implements ListChange<T> {
        public Added {
            items = List.copyOf(items);
        }
    }

    record Removed<T>(int index, int count) implements ListChange<T> {
    }

    record Replaced<T>(int index, T item) implements ListChange<T> {
    }

    record Reset<T>(List<T> items) implements ListChange<T> {
        public Reset {
            items = List.copyOf(items);
        }
    }
}
