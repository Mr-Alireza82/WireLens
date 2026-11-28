package io.github.mralireza82.wirelens.adapter.storage.sqlite;

import io.github.mralireza82.wirelens.inspection.application.render.Radix;
import io.github.mralireza82.wirelens.inspection.application.render.RenderSettings;
import io.github.mralireza82.wirelens.inspection.application.render.TextEncoding;
import io.github.mralireza82.wirelens.presentation.traffic.settings.UserSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class SqliteSettingsRepositoryTest {
    @TempDir
    Path folder;

    @Test
    void remembersSettings() throws Exception {
        SqliteSettingsRepository repository = new SqliteSettingsRepository(folder.resolve("nested/wirelens.db"));
        assertThat(repository.load()).isEqualTo(UserSettings.DEFAULTS);

        UserSettings changed = UserSettings.DEFAULTS.withListen("0.0.0.0", "7000").withDestination("::1", "8584")
                .withViews(new RenderSettings(TextEncoding.EBCDIC_037, Radix.BINARY, "-", 0), RenderSettings.DEFAULT)
                .withDarkTheme(false);
        repository.save(changed);
        assertThat(repository.load()).isEqualTo(changed);
        assertThat(new SqliteSettingsRepository(folder.resolve("nested/wirelens.db")).load())
                .as("survives a restart").isEqualTo(changed);

        repository.put("view.source.radix", "BASE64");
        assertThat(repository.load().sourceView()).isEqualTo(RenderSettings.DEFAULT);
        repository.put("history.limit", "lots");
        assertThat(repository.load().historyLimit()).isEqualTo(UserSettings.DEFAULTS.historyLimit());
    }

    @Test
    void twoCopiesOfTheAppKeepEachOthersChanges() {
        Path db = folder.resolve("shared.db");
        SqliteSettingsRepository first = new SqliteSettingsRepository(db);
        SqliteSettingsRepository second = new SqliteSettingsRepository(db);
        UserSettings firstView = first.load();
        UserSettings secondView = second.load();

        first.save(firstView.withListen("0.0.0.0", "5000"));
        second.save(secondView.withDarkTheme(false));

        UserSettings merged = new SqliteSettingsRepository(db).load();
        assertThat(merged.listenAddress()).as("first copy's change").isEqualTo("0.0.0.0");
        assertThat(merged.listenPort()).isEqualTo("5000");
        assertThat(merged.darkTheme()).as("second copy's change").isFalse();
    }

    @Test
    void concurrentWritersNeverFailOrCorruptTheFile() throws Exception {
        Path db = folder.resolve("busy.db");
        int copies = 4;
        int savesEach = 40;
        List<SqliteSettingsRepository> repositories = new ArrayList<>();
        for (int i = 0; i < copies; i++) {
            repositories.add(new SqliteSettingsRepository(db));
        }
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(copies);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int i = 0; i < copies; i++) {
                SqliteSettingsRepository repository = repositories.get(i);
                int copy = i;
                done.add(pool.submit(() -> {
                    start.await();
                    UserSettings settings = repository.load();
                    for (int n = 0; n < savesEach; n++) {
                        settings = settings.withListen("10.0.0." + copy, Integer.toString(6000 + n));
                        repository.save(settings);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : done) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }
        for (SqliteSettingsRepository repository : repositories) {
            assertThat(repository.failedSaves()).as("no save gave up on a locked database").isZero();
        }
        UserSettings last = new SqliteSettingsRepository(db).load();
        assertThat(last.listenAddress()).matches("10\\.0\\.0\\.[0-3]");
        assertThat(last.listenPort()).isEqualTo(Integer.toString(6000 + savesEach - 1));
    }
}
