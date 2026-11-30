WireLens 1.1.0 adds a network-layer log: what happens on the wire, line by line, without the bytes.

**Windows, no install:** download `WireLens-1.1.0-windows-x64-portable.zip`, unzip it anywhere and run
`WireLens\WireLens.exe`. It carries its own Java runtime, so nothing else is needed. Settings and logs are kept in
`%LOCALAPPDATA%\WireLens`.

The `-debug` zip is the same app with a console window that shows the network log live:

```
17:03:12.480  tcp  source(10.0.0.5:51234) → proxy(10.0.0.2:9000)  SYN
17:03:12.480  tcp  proxy(10.0.0.2:9000) → source(10.0.0.5:51234)  SYN-ACK
17:03:12.481  tcp  source(10.0.0.5:51234) → proxy(10.0.0.2:9000)  ACK · handshake complete in 0.4 ms
17:03:12.483  #3 opened  source(10.0.0.5:51234) → proxy(10.0.0.2:9000) → destination(10.0.0.9:8583)
17:03:12.510  #3 event: source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B
17:03:12.511  #3 event: held H2 · source(10.0.0.5:51234) → destination(10.0.0.9:8583) 48 B
17:03:14.590  #3 closed by source after 2.1 s · 480 B in / 512 B out
```

**New**
- Connection lines: opened, failed and closed, with every end's IP and port, who closed, duration and totals.
- Event lines for each message, typed send, end of stream and hold decision (held, forwarded, edited and
  forwarded, dropped), with sizes only.
- TCP handshakes (SYN, SYN-ACK, ACK) and FIN/RST, read with the bundled WinDivert driver. Windows only lets a
  program load a packet driver with administrator rights: run WireLens as administrator to see them. Without it
  the app works as before and the log says why handshakes are not shown. WinDivert only watches; it never
  changes or blocks traffic.

**Other**
- Build workflows moved to the Node 24 versions of the GitHub actions.

WinDivert 2.2.2 is included unmodified under the LGPLv3; see `app\windivert\NOTICE.txt` and `LICENSE.txt`.
