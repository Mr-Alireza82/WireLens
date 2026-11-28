package io.github.mralireza82.wirelens.adapter.gui.javafx.viewmodel;

import io.github.mralireza82.wirelens.adapter.gui.javafx.bind.FxState;
import io.github.mralireza82.wirelens.kernel.net.Endpoint;
import io.github.mralireza82.wirelens.presentation.traffic.state.EndpointInput;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.StringProperty;

import java.util.Optional;

/** JavaFX face of {@link EndpointInput}: the same state as properties the text fields can bind to. */
public final class FxEndpointInput {
    private final EndpointInput input;
    private final StringProperty address;
    private final StringProperty port;
    private final ReadOnlyStringProperty addressError;
    private final ReadOnlyStringProperty portError;
    private final ReadOnlyBooleanProperty valid;

    public FxEndpointInput(EndpointInput input) {
        this.input = input;
        address = FxState.twoWayString(input.address());
        port = FxState.twoWayString(input.port());
        addressError = FxState.string(input.addressError());
        portError = FxState.string(input.portError());
        valid = FxState.bool(input.valid());
    }

    /** A free-standing input, e.g. for a dialog. */
    public FxEndpointInput(String initialAddress, String initialPort) {
        this(new EndpointInput(initialAddress, initialPort));
    }

    public StringProperty address() {
        return address;
    }

    public StringProperty port() {
        return port;
    }

    public ReadOnlyStringProperty addressError() {
        return addressError;
    }

    public ReadOnlyStringProperty portError() {
        return portError;
    }

    public ReadOnlyBooleanProperty valid() {
        return valid;
    }

    public Optional<Endpoint> endpoint() {
        return input.endpoint();
    }

    public void set(Endpoint endpoint) {
        input.set(endpoint);
    }
}
