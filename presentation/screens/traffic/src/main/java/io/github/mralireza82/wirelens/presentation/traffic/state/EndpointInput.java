package io.github.mralireza82.wirelens.presentation.traffic.state;

import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.kernel.net.IpAddress;
import io.github.mralireza82.wirelens.kernel.net.Port;
import io.github.mralireza82.wirelens.presentation.observable.Observable;
import io.github.mralireza82.wirelens.presentation.observable.State;

import java.util.Optional;

/**
 * An IP address and port being typed, validated on every keystroke with the domain's own rules. The view shows
 * {@link #addressError()} and {@link #portError()} next to the fields and disables actions while invalid, so an
 * invalid endpoint can never be submitted.
 */
public final class EndpointInput {
    private final State<String> address;
    private final State<String> port;
    private final Observable<String> addressError;
    private final Observable<String> portError;
    private final Observable<Boolean> valid;

    public EndpointInput(String initialAddress, String initialPort) {
        address = State.of(initialAddress);
        port = State.of(initialPort);
        addressError = State.derived(() -> IpAddress.validate(address.get()).orElse(""), address);
        portError = State.derived(() -> Port.validate(port.get()).orElse(""), port);
        valid = State.derived(() -> addressError.get().isEmpty() && portError.get().isEmpty(), addressError,
                portError);
    }

    public State<String> address() {
        return address;
    }

    public State<String> port() {
        return port;
    }

    /** Empty when the address is valid, otherwise a message for the user. */
    public Observable<String> addressError() {
        return addressError;
    }

    public Observable<String> portError() {
        return portError;
    }

    public Observable<Boolean> valid() {
        return valid;
    }

    /** The endpoint if both fields are valid. */
    public Optional<Endpoint> endpoint() {
        if (!valid.get()) {
            return Optional.empty();
        }
        return Optional.of(new Endpoint(IpAddress.parse(address.get()), Port.parse(port.get())));
    }

    /** Shows an endpoint in the fields, e.g. after loading settings. */
    public void set(Endpoint endpoint) {
        address.set(endpoint.address().toString());
        port.set(endpoint.port().toString());
    }
}
