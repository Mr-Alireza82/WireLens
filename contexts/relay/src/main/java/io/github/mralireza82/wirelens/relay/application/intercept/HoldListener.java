package io.github.mralireza82.wirelens.relay.application.intercept;

import io.github.mralireza82.wirelens.kernel.bytes.Payload;
import io.github.mralireza82.wirelens.relay.domain.intercept.HeldMessage;

/** What hold mode did with a message, for logs. Called on the thread that made the decision; must not block. */
public interface HoldListener {
    void held(HeldMessage message);

    /** @param sent the bytes that went on; differ from the message's payload when {@code edited} */
    void forwarded(HeldMessage message, Payload sent, boolean edited);

    void dropped(HeldMessage message);
}
