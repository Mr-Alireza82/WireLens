# WireLens architecture

This document explains how WireLens is organised, how data flows from a socket to the screen, how threads
cooperate, and how to extend the application.

## 1. Modules and the dependency rule

WireLens is a **hexagonal** application (also called *ports and adapters*) organised with DDD. The core
does not know which networking library, file format, database or UI toolkit is used. It defines **ports**
(interfaces), and **adapters** implement them. Every box is a Gradle module, and
`quality/architecture-tests` (ArchUnit) checks the rules below on every build.

```mermaid
flowchart TB
    subgraph Apps["apps (one per platform)"]
        win[apps/windows<br/>Main]
    end
    subgraph DI["di"]
        dagger[di/dagger<br/>desktop wiring]
    end
    subgraph Adapters["adapters (by technology)"]
        fx[gui/javafx<br/>MVVM]
        tcp[connection/tcp<br/>TcpRelayEngine]
        wd[capture/windivert<br/>WinDivertTap]
        file[storage/file<br/>JSON Lines · report · .bin]
        sql[storage/sqlite<br/>settings]
    end
    subgraph Presentation["presentation (plain Java)"]
        screen[screens/traffic<br/>view models · layout spec · settings]
        layout[layout<br/>size classes · splits]
    end
    subgraph Contexts["contexts (bounded contexts)"]
        relay[relay<br/>domain + application]
        insp[inspection<br/>rendering · filters · statistics]
    end
    subgraph Shared
        kernel[kernel]
        tokens[design-tokens]
    end
    win --> dagger --> fx & tcp & wd & file & sql
    fx --> screen & tokens
    sql --> screen
    screen --> layout & insp
    tcp --> relay
    wd --> relay
    file --> insp
    insp --> relay --> kernel
```

Rules (each one is an ArchUnit test):

* `shared/kernel` and `shared/design-tokens` depend only on the JDK.
* `contexts/relay` knows only the kernel; inside it, `domain` never imports `application`.
* `contexts/inspection` is downstream of relay (it reads the `TrafficEvent`s relay publishes) and knows
  nothing of presentation or adapters.
* `presentation` is plain Java: no JavaFX, Android, SQL or sockets. `presentation/layout` depends on nothing.
* The core (kernel, contexts, presentation, tokens) imports no framework: no JavaFX, Dagger, `javax.inject`
  or JDBC. Core classes carry no injection annotations; `di/dagger` creates them with plain constructors.
* Adapters never depend on each other. Only `di` and `apps` know concrete adapters, and apps get their
  objects from `di` instead of calling adapter constructors.

### Platforms

A technology is not a platform: JavaFX runs on Windows and Linux, SQLite on all three platforms, and the
TCP relay (`java.net`) on Windows, Linux and Android. So adapters are grouped by technology and reused, and
each platform is a thin composition root: `apps/<platform>` holds `Main`, platform-only code and packaging,
and picks its DI module (`di/dagger` for desktop, `di/hilt` for Android). The Android modules
(`adapters/gui/compose`, `adapters/storage/room`, `di/hilt`, `apps/android`) need the Android Gradle plugin,
so they are documented folders and are not in `settings.gradle.kts` yet.

### Screens and size classes

How a screen looks at a given window size is a **presentation** decision, made once for every GUI:

* `presentation/layout` defines the vocabulary: `WidthClass` (COMPACT < 600 dp, MEDIUM < 840, EXPANDED
  < 1200, LARGE < 1600, EXTRA_LARGE) and `HeightClass` (COMPACT < 480, MEDIUM < 900, EXPANDED), the
  Material 3 window size classes; `Arrangement` (side by side, stacked, one at a time); and `Split` (a
  fraction plus minimums in dp).
* `presentation/screens/traffic` has `TrafficScreenLayout.forSize(...)`: the rules for the traffic screen,
  with unit tests for every size class.
* A GUI adapter only draws the result. `MainView` (JavaFX) listens to the window size, and when the size
  class changes it moves the same panel objects between a `SplitPane` (horizontal or vertical) and a
  `TabPane`, so nothing is re-created and no state is lost. Within a class everything stretches: splits use
  fractions, toolbars wrap (`FlowPane`), and there are no fixed sizes.
* Sizes are density-independent: on Android `dp = px / density` (a 720 px wide POS screen at density 2 is
  360 dp, so COMPACT); JavaFX scene coordinates are already logical pixels.

Colours are tokens too: `shared/design-tokens` holds the dark and light palettes as plain numbers (`Rgba`).
The JavaFX adapter turns them into the CSS variables that the AtlantaFX theme and `wirelens.css` use
(`TokenStylesheet`); a test fails if `wirelens.css` hard-codes a colour. A Compose adapter will map the same
palette to its own colour scheme.

## 2. The domain model

| Type | Kind | Notes |
|---|---|---|
| `IpAddress` | Value object | Strict IPv4 / IPv6 literal parser (no DNS). It rejects ambiguous input such as `010.0.0.1` and zone ids, writes RFC 5952 canonical text, and gives user-facing error messages. |
| `Port`, `Endpoint` | Value objects | `Endpoint` prints `[v6]:port` and parses its own output. |
| `Payload` | Value object | Immutable bytes. Copied in and never handed out, so it is safe to share between threads and between the two legs. |
| `ConnectionId`, `Link`, `Side`, `Direction` | Value objects | A `Link` is one leg (`SOURCE` = client ↔ proxy, `DESTINATION` = proxy ↔ server) with both socket ends. |
| `TrafficEvent` | Sealed interface | `ConnectionOpened`, `DataTransferred`, `StreamEnded`, `ConnectionClosed`, `ConnectionFailed`, `Notice`. Because the hierarchy is sealed, every `switch` is exhaustive, and the compiler flags any consumer that forgets a new event type. |
| `ProxyConfiguration` | Value object | Listen and destination endpoints, buffer size and connect timeout. |

**Raw bytes are the single source of truth.** No event stores decoded text. Every representation (text,
numbers, hex dump, raw hex) is a pure function of `Payload` plus the view's `RenderSettings`.

## 3. Ports

| Port | Direction | Implemented by |
|---|---|---|
| `ProxyControl` (start, stop, change destination, status) | inbound | `ProxyService` |
| `ConnectionCommands` (send typed bytes, disconnect) | inbound | `ProxyService` |
| `HoldCommands` (hold on/off, forward, edit, drop, send copy) | inbound | `HoldService` |
| `RelayEngine` / `RunningRelay` | outbound | `TcpRelayEngine` / `TcpRelay` |
| `TrafficGate` (asked before each chunk is forwarded) | outbound, implemented by the core | `HoldService` (or `TrafficGate.OPEN`) |
| `OneShotSender` (send a copy, collect the reply) | outbound | `TcpOneShotSender` |
| `TrafficEventSink` | outbound (Observer) | `TrafficStatistics`, `FxEventBridge`, `NetworkLog`, composed by `CompositeEventSink` |
| `PacketTap` (watch the relay's TCP control segments) | outbound | `WinDivertTap` (or `PacketTap.NONE`) |
| `CaptureExporter` / `CaptureImporter` | outbound | `JsonLinesCapture`, `TextReportExporter` |
| `PayloadFileWriter` | outbound | `RawPayloadWriter` |
| `SettingsRepository` | outbound | `SqliteSettingsRepository` (or an in-memory one in demo mode) |

## 4. From socket to screen

```mermaid
sequenceDiagram
    participant C as Client
    participant P as TcpRelay pump (thread)
    participant D as Destination
    participant S as CompositeEventSink
    participant St as TrafficStatistics
    participant B as FxEventBridge queue
    participant UI as FX thread (≤15×/s)

    C->>P: bytes
    P->>S: DataTransferred(SOURCE, INBOUND)
    S->>St: count (LongAdder)
    S->>B: enqueue (lock-free)
    P->>D: write (under the leg's write lock)
    P->>S: DataTransferred(DESTINATION, OUTBOUND)
    UI->>B: drain batch
    UI->>UI: panels append entries, ListView shows visible rows
```

* The relay publishes **before** forwarding on the receiving leg and **after** a successful write on the
  sending leg. A failed write therefore shows up as received on one side plus an error on the other,
  which is exactly what happened.
* An end of stream is forwarded as a TCP **half-close** (`shutdownOutput`). A connection ends only when
  both directions have finished, so request/response protocols that close their sending side early still
  receive their answer.
* The first cause wins as the close reason: a peer closing, an error, the user disconnecting, or the
  proxy stopping. Once teardown starts, the socket errors it triggers are expected and are not reported.

### Hold mode

Holding is an application concern, so the TCP adapter only knows one question: *may I forward this?*
After a pump reads a chunk and publishes it as received, it calls `TrafficGate.admit(link, payload)`.

* With Hold off, `HoldService` answers `Forward` at once (one lock, no allocation beyond the decision).
* With Hold on for that side, it records a `HeldMessage`, notifies the UI, and blocks the pump's
  thread on a `CompletableFuture<HoldDecision>`. Blocking that thread is cheap, and it
  gives exactly the right semantics: later bytes of the same connection and direction queue up behind
  the held one in the socket (TCP back-pressure), while every other connection and the opposite
  direction keep flowing.
* The user's decision completes the future: `Forward(payload, edited)` or `Drop`. Edited bytes are
  written with `DataOrigin.EDITED`, so captures and exports show what was changed.
* When a connection ends, the relay calls `TrafficGate.release(id)`, which completes anything still held
  for it with `Drop`, so no thread is ever left waiting on a dead connection. Turning Hold off forwards
  whatever is waiting.

### Network log

`NetworkLog` (in `contexts/relay`, application layer) turns what happens on the wire into one line each on the
logger `io.github.mralireza82.wirelens.network`. It is an Observer three times over: a `TrafficEventSink` for
connections and data, a `HoldListener` for hold decisions, and a `ProxyService` status listener that opens a
`PacketTap` capture while the relay runs and closes it when the relay stops or its address changes.

* Connection lines (opened, failed, closed) and TCP segments are INFO, so the log file keeps them. Data events
  and hold decisions are DEBUG, shown by the debug build's console. Payload bytes are never logged.
* `WinDivertTap` (`adapters/capture/windivert`) loads the unmodified WinDivert DLL through JNA and opens a
  **sniff-only** handle (`SNIFF | RECV_ONLY`): packets are copied, never held or changed, so the relay behaves
  the same with or without it. The filter keeps only SYN, FIN, RST and pure ACK segments on the listen port
  and to or from the destination, so data packets never cross into Java. `TcpPacketParser` reads the IPv4 or
  IPv6 and TCP headers from a 128-byte snapshot.
* Loading a packet driver needs administrator rights on Windows. Without them `WinDivertTap.open` throws an
  `IOException`, `NetworkLog` says so once and falls back to **socket-derived** `tcp` lines, which need no rights:
  the client's `ConnectionOpened` is an accepted handshake, the time from it to the destination's
  `ConnectionOpened` is our connect's handshake, an inbound `StreamEnded` is the peer's FIN and an outbound one
  ours, and "connection refused" / "connection reset" are RSTs. With capture on, those lines are left to the real
  packets so nothing is shown twice.

## 5. Threading model

| Thread | Work |
|---|---|
| Accept-loop thread | `ServerSocket.accept()`, then hands the client to a `RelayedConnection`. |
| 2 threads per connection | One pump in each direction, using plain blocking streams. Platform threads by default; `-Dwirelens.relay.threads=virtual` switches to virtual threads. |
| Any thread → `TrafficEventSink` | Must not block. Statistics use `LongAdder`; the bridge appends to a `ConcurrentLinkedQueue`. |
| FX application thread | `AnimationTimer` drains the bridge at most 15×/s, and a `Timeline` samples statistics every 500 ms. |
| `wirelens-ui-tasks` (1 platform thread) | Blocking work requested by the UI: start/stop, export, import, send, saving settings. |

Writes to one socket can come from the relay pump and from the user's send box at the same time. Each
`Leg` serialises them with a `ReentrantLock` rather than `synchronized`, which avoids pinning virtual
threads to their carrier while they block on I/O (Java 21).

`ProxyService` changes its state machine under its monitor and notifies listeners only after releasing
it. The UI's listener re-posts to the FX thread with `Platform.runLater`.


**Why platform threads by default.** WireLens started on virtual threads. On Windows with JDK 26, a
multi-megabyte burst through the relay sometimes stalled for good: a thread dump showed the relay's pump
blocked writing to the client socket while the client was blocked reading from it, which is a missed
wake-up in the JDK's virtual-thread socket support on that platform. Linux and JDK 21 were unaffected.
Platform threads call the OS's blocking socket calls directly, so they can't hit that. An inspection proxy
holds hundreds of connections, not hundreds of thousands, so the extra memory doesn't matter. The code
didn't change: the same linear pump runs on either kind of thread.
## 6. Keeping memory and the UI under control

A relay can move hundreds of megabytes per second, far more than a person can read. Three limits keep
WireLens stable:

1. **Bridge queue**: at most 200,000 events *and* 48 MiB of payload waiting for the UI. Beyond that,
   data events are counted and dropped *for display only*, and a notice tells the user. Statistics are
   fed directly and stay exact.
2. **Panel history**: each panel keeps at most N entries (50,000 by default) *and* 96 MiB of payload,
   dropping the oldest first. The two legs share the same `Payload` instance for relayed bytes, so the
   memory is not doubled.
3. **Rendering**: the `ListView` is virtualized and only visible cells render. Previews are capped at
   48 bytes for numbers and 160 for text, while the inspector shows everything. Each `TrafficEntry`
   caches its last preview, so scrolling never re-renders a row. Per-byte digits come from 256-entry
   lookup tables built once.

Measured result (45 s, `--stress`, 4 cores, software rendering): about 350 MB/s relayed, about 85,000
data events per second, a flat heap, and worst frame gaps similar to an idle window.

## 7. The UI: MVVM

* **View models** (`TrafficScreenModel`, `TrafficPanelModel`, `EndpointInput`) live in
  `presentation/screens/traffic` and are plain Java. They keep all screen state in the small kit from
  `presentation/observable` (`State`, derived values, `ListState` with fine-grained `ListChange`s) and
  contain the UI logic: validation, limits, pause, filter, sorting, send-box parsing, and start/stop rules.
  They get their executors (`background`, `ui`) as constructor arguments, so tests run them synchronously
  without a toolkit, and ArchUnit makes sure no JavaFX class ever reaches them.
* **The JavaFX bridge** (`bind.FxState` plus `viewmodel.MainViewModel`, `TrafficPanelViewModel`,
  `FxEndpointInput`) wraps each state in a JavaFX property or list, two-way where the user edits it. It
  holds no rules. List changes pass through one by one ("3 rows added at the end"), so the `ListView`
  keeps its scroll position and selection.
* **Views** (`HeaderView`, `TrafficPanelView`, `EntryCell`, `InspectorView`) only build controls and
  bind to properties.
* **The displayed list** (`DisplayedEntries`) is maintained incrementally: binary-search inserts and
  removals in the chosen sort order, one change for the common "new rows in arrival order" case. A filter
  or sort change rebuilds it once.
* Validation reuses the domain: `EndpointInput` derives its error message from `IpAddress.validate(...)`, so
  the UI and the core can never disagree about what a valid address is.

## 8. Design patterns used

| Pattern | Where |
|---|---|
| Hexagonal / ports and adapters | Module layout, `port.in` / `port.out` |
| Value object | `IpAddress`, `Endpoint`, `Payload`, `RenderSettings`, `StatisticsSnapshot`, … |
| Observer | `TrafficEventSink`, status listeners, `presentation/observable` (`State`, `ListState`) |
| Composite | `CompositeEventSink` (fan-out with isolation of failing subscribers) |
| Facade / application service | `ProxyService`, `HoldService` |
| Gate / interceptor (with futures as the rendezvous) | `TrafficGate`, `HoldService`, `HoldDecision` (sealed) |
| State machine | `ProxyState` transitions in `ProxyService` |
| Strategy | `TextEncoding` (decoding), `Radix`, exporters behind `CaptureExporter` |
| Specification | `TrafficFilter` (a `Predicate<TrafficEvent>`) |
| Flyweight | `ByteDigits` lookup tables shared by every render |
| Producer/consumer with batching | `FxEventBridge` |
| MVVM | view models in `presentation/screens/traffic`, views in `adapters/gui/javafx` |
| Adapter / bridge | `FxState` (presentation state to JavaFX properties and lists) |
| Composition root / dependency injection | `di/dagger` (`DesktopModule`, `DesktopComponent`), `apps/windows` `Main` |

## 9. Use of the base-conversion library

`contexts/inspection` and `adapters/storage/file` depend on `com.github.Mr-Alireza82:Base-Conversion` (JitPack):

* `BaseConversion.toDigits` builds the per-byte digit tables for every radix, padded to a fixed width:
  8 digits for binary, 3 for octal and decimal, 2 for hex.
* `ByteEncoding.toHex` produces the canonical raw-hex copy format and the JSON Lines payload field.
  `ByteEncoding.fromHex` reads it back.
* `ByteEncoding.fromHex` / `fromBits` and `BaseConversion.toNumber` parse what the user types in the send
  box.

The library's `Base` type stays inside `contexts/inspection`, behind WireLens' own `Radix` enum, so the UI never
depends on it directly.

## 10. Extending WireLens

| Goal | What to add |
|---|---|
| A new character encoding | A constant in `TextEncoding`. It appears in the menus automatically. |
| A new export format | A class implementing `CaptureExporter` in `adapters/storage/file`, provided in `di/dagger` `DesktopModule`. |
| UDP, SOCKS5 or TLS relaying | An adapter (e.g. `adapters/connection/udp`) implementing `RelayEngine` that publishes the same `TrafficEvent`s. The UI needs no change. |
| Protocol decoding (e.g. ISO 8583 fields) | A new rendering strategy in `inspection.application.render` plus an inspector tab. |
| A different UI (Compose, CLI, web) | A new driving adapter that uses `ProxyControl`, subscribes to `CompositeEventSink` and draws `TrafficScreenLayout`. |
| A new platform | `apps/<platform>` with its `Main`, and a DI module that picks the adapters for it. |
| A new screen | `presentation/screens/<screen>` with its layout rules per size class, then one view per GUI adapter. |
