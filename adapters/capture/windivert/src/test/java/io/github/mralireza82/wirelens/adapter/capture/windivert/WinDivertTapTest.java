package io.github.mralireza82.wirelens.adapter.capture.windivert;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.relay.application.port.out.PacketTap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WinDivertTapTest {
    @Test
    void explainsWhyCaptureIsUnavailableInsteadOfFailingTheApp(@TempDir Path empty) {
        WinDivertTap tap = new WinDivertTap(empty, Clock.systemUTC());

        assertThatThrownBy(() -> tap.open(new PacketTap.Scope(9000, Endpoint.of("127.0.0.1", 8583)), s -> { }))
                .isInstanceOf(IOException.class)
                .message().containsAnyOf("Windows only", "missing");
    }

    @Test
    void turnsTheCommonWindowsErrorsIntoAdvice() {
        assertThat(WinDivertTap.explain(5)).contains("administrator");
        assertThat(WinDivertTap.explain(1275)).contains("blocked");
        assertThat(WinDivertTap.explain(4242)).contains("4242");
    }
}
