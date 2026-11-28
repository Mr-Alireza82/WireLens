package io.github.mralireza82.wirelens.presentation.observable;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StateTest {
    @Test
    void notifiesOnlyRealChanges() {
        State<String> name = State.of("a");
        List<String> seen = new ArrayList<>();
        Subscription subscription = name.subscribe(seen::add);
        name.set("a");
        name.set("b");
        name.update(v -> v + "c");
        subscription.cancel();
        name.set("z");
        assertThat(seen).containsExactly("b", "bc");
    }

    @Test
    void derivedFollowsItsInputs() {
        State<Integer> a = State.of(1);
        State<Integer> b = State.of(2);
        Observable<Integer> sum = State.derived(() -> a.get() + b.get(), a, b);
        List<Integer> seen = new ArrayList<>();
        sum.subscribe(seen::add);
        a.set(5);
        b.set(2);
        b.set(3);
        assertThat(sum.get()).isEqualTo(8);
        assertThat(seen).containsExactly(7, 8);
    }

    @Test
    void listReportsFineGrainedChanges() {
        ListState<String> list = ListState.create();
        List<ListChange<String>> changes = new ArrayList<>();
        list.subscribe(changes::add);
        list.addAll(List.of("a", "b", "c"));
        list.remove(0, 2);
        list.set(0, "C");
        list.add("d");
        list.clear();
        list.clear();
        assertThat(changes).containsExactly(
                new ListChange.Added<>(0, List.of("a", "b", "c")),
                new ListChange.Removed<>(0, 2),
                new ListChange.Replaced<>(0, "C"),
                new ListChange.Added<>(1, List.of("d")),
                new ListChange.Reset<>(List.of()));
        assertThat(list.items()).isEmpty();
    }
}
