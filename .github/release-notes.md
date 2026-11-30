WireLens 1.2.0: TCP handshakes in the network log without administrator rights, and an easier-to-scan format.

**Windows, no install:** download `WireLens-1.2.0-windows-x64-portable.zip`, unzip it anywhere and run
`WireLens\WireLens.exe`. The `-debug` zip is the same app with a console window that shows the network log live.

```
17:03:12.480  tcp  handshake  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) · SYN, SYN-ACK, ACK (accepted)
17:03:12.482  tcp  handshake  proxy(10.0.0.2:60001) → destination(10.0.0.9:8583) · SYN, SYN-ACK, ACK in 1.3 ms
17:03:12.483  #3 opened  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) → destination(10.0.0.9:8583)
17:03:12.510  #3 event: source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B
17:03:14.588  tcp  FIN        source(10.0.0.5:51234) → proxy(10.0.0.2:9000)
17:03:14.590  #3 closed by source after 2.1 s · 480 B in / 512 B out
```

**New**
- Handshake, FIN and RST lines for every connection with no special rights: WireLens reads them from its own
  sockets, and times the handshake with the destination.
- The TCP flags come first, in their own column, so a handshake reads top to bottom.
- Run as administrator, the bundled WinDivert driver still shows each real SYN, SYN-ACK, ACK, FIN and RST packet
  instead.

WinDivert 2.2.2 is included unmodified under the LGPLv3; see `app\windivert\NOTICE.txt` and `LICENSE.txt`.
