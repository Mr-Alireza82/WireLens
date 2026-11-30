package io.github.mralireza82.wirelens.adapter.capture.windivert;

import com.sun.jna.Library;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

/** The few WinDivert 2.x functions WireLens uses (see WinDivert.html in the WinDivert distribution). */
interface WinDivertLibrary extends Library {
    /** WINDIVERT_LAYER_NETWORK: IP packets. */
    int LAYER_NETWORK = 0;
    /** WINDIVERT_FLAG_SNIFF: copy packets, never block or change them. */
    long FLAG_SNIFF = 0x0001;
    /** WINDIVERT_FLAG_RECV_ONLY: this handle never sends. */
    long FLAG_RECV_ONLY = 0x0004;
    /** WINDIVERT_SHUTDOWN_BOTH: wake a blocked receive so the handle can be closed. */
    int SHUTDOWN_BOTH = 3;
    /** sizeof(WINDIVERT_ADDRESS) in WinDivert 2.x. */
    int ADDRESS_SIZE = 80;

    Pointer WinDivertOpen(String filter, int layer, short priority, long flags);

    boolean WinDivertRecv(Pointer handle, Pointer packet, int packetLength, IntByReference receivedLength,
                          Pointer address);

    boolean WinDivertShutdown(Pointer handle, int how);

    boolean WinDivertClose(Pointer handle);
}
