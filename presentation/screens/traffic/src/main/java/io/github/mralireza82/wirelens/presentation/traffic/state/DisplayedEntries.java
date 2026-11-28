package io.github.mralireza82.wirelens.presentation.traffic.state;

import io.github.mralireza82.wirelens.presentation.observable.ListState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * What a panel's list shows: the entries that pass the filter, in the chosen order. Kept up to date
 * incrementally (binary-search inserts and removes), so a UI list sees "row added at 0" rather than a new list on
 * every packet and keeps its scroll position and selection. A filter or order change rebuilds it once.
 */
final class DisplayedEntries {
    private static final Comparator<TrafficEntry> ARRIVAL = Comparator.comparingLong(TrafficEntry::number);

    private final ListState<TrafficEntry> shown = ListState.create();
    private Predicate<TrafficEntry> filter = entry -> true;
    private Comparator<TrafficEntry> order = ARRIVAL;

    ListState<TrafficEntry> list() {
        return shown;
    }

    void rebuild(List<TrafficEntry> all, Predicate<TrafficEntry> newFilter, SortOrder sortOrder) {
        filter = newFilter;
        order = sortOrder.comparator().orElse(ARRIVAL);
        List<TrafficEntry> next = new ArrayList<>(all.size());
        for (TrafficEntry entry : all) {
            if (filter.test(entry)) {
                next.add(entry);
            }
        }
        next.sort(order);
        shown.setAll(next);
    }

    /** Entries left the history (oldest first) and others arrived (in arrival order). */
    void update(List<TrafficEntry> dropped, List<TrafficEntry> added) {
        List<TrafficEntry> leaving = new ArrayList<>();
        for (TrafficEntry entry : dropped) {
            if (filter.test(entry)) {
                leaving.add(entry);
            }
        }
        if (isPrefix(leaving)) {
            shown.remove(0, leaving.size()); // arrival order: the oldest rows are on top, one change
        } else {
            for (TrafficEntry entry : leaving) {
                int index = Collections.binarySearch(shown.items(), entry, order);
                if (index >= 0) {
                    shown.remove(index, 1);
                }
            }
        }
        List<TrafficEntry> matching = new ArrayList<>(added.size());
        for (TrafficEntry entry : added) {
            if (filter.test(entry)) {
                matching.add(entry);
            }
        }
        if (matching.isEmpty()) {
            return;
        }
        matching.sort(order);
        if (shown.isEmpty() || order.compare(shown.get(shown.size() - 1), matching.getFirst()) < 0) {
            shown.addAll(matching); // the common case in arrival order: one "added at the end" change
            return;
        }
        for (TrafficEntry entry : matching) {
            int index = Collections.binarySearch(shown.items(), entry, order);
            shown.addAll(index < 0 ? -index - 1 : index, List.of(entry));
        }
    }

    private boolean isPrefix(List<TrafficEntry> leaving) {
        if (leaving.size() > shown.size()) {
            return false;
        }
        for (int i = 0; i < leaving.size(); i++) {
            if (shown.get(i) != leaving.get(i)) {
                return false;
            }
        }
        return true;
    }

    void clear() {
        shown.clear();
    }
}
