# Android engine — implementation notes (2.63.1)

Refactor of repository snapshot `70260accbe1c328c4ba7fa8e838192acb66cfed7`, based on the supplied Android engine proposal. The existing app module, Compose screens, CTG wire protocol, radio adapters, ITS codecs, MQTT topics, and persisted preference/spool formats remain in place. No firmware or non-Android source was changed.

## Ownership and dependencies

```mermaid
flowchart TD
  A[Activity: platform requests] --> VM[MainViewModel]
  VM -->|typed SessionCommand| R[SessionRepository]
  R --> H[Android service host]
  H --> E[SessionEngine: serialized coordinator]
  E --> U[ConnectionNode: USB / BLE]
  E --> P[ReplayNode: PCAP]
  U --> G[FrameGraph: session fence + fan-out]
  P --> G
  G -->|bounded FIFO| W[RecorderNode]
  G -->|bounded FIFO| M[MqttPublisherNode]
  M --> S[Durable spool]
  S --> N[MQTT network worker]
  G -->|bounded mailbox| D[ObservationDecoder]
  D --> T[StationStoreNode]
  D --> I[IntersectionStoreNode]
  D --> L[MapStoreNode]
  T --> E
  I --> E
  L --> E
  E -->|immutable SessionSnapshot| R
  R -->|StateFlow / feature flows| VM
  VM -->|MainUiState| C[Compose screens]
```

| Package / class | Responsibility |
| --- | --- |
| `bridge/CitsBridgeService` | Android lifecycle, command decoding and foreground-service hosting. No packet processing or UI-state reconstruction. |
| `engine/SessionEngine` | Single serialized owner of session changes, routing, retries, TX control, platform prerequisites and publishing aggregate state. Each service instance has a distinct Handler; their shared process Looper orders old cleanup ahead of new initialization. |
| `engine/ConnectionNode` | One USB/BLE attempt, transport lifetime, one CTG parser, reader and ordered TX worker. A closed attempt is never reused. |
| `engine/ReplayNode` | PCAP input ownership, recorded timestamps/radio metadata, playback timing and EOF/failure notification. |
| `engine/FrameGraph` | Source generation fence and typed nonblocking fan-out. Successful local TX can go to recorder/MQTT, not the received-observation stores. |
| `engine/RecorderNode` | Asynchronous document creation/open, ordered frame writing, periodic flush, and finalization. A replacement waits for the previous writer to close before opening its destination. |
| `engine/MqttPublisherNode` | Independently supervised spool and network workers, bounded enqueue, retry/backoff, client ownership and error/counter state. |
| `engine/ObservationDecoder`, `ObservationStoreNodes` | Decode once, deliver typed observations independently to station, intersection and map stores. |
| `data/SessionRepository` | Application-owned read-only session StateFlow, feature-specific flows and command API; rejects updates from a replaced service owner. |
| `data/SessionIntentCodec` | Android Intent adapter for service launch; no Intent or broadcast-based feature state in the ViewModel. |
| `ui/MainViewModel` | Retained immutable presentation state, combined `MainUiState`, capture/replay commands, input parsing and platform continuations. |
| `MainActivity` | Permission/document selection, USB inventory, sensor and window integration, forwarding platform results; renders Compose from lifecycle-aware collection. |

## Data and queue contracts

An `EngineFrame` contains a `SourceSession` generation/source, the original `CitsPacket`, observation wall time, and direction. The producer transfers ownership of the payload; all downstream users must treat the byte array as read-only. The graph rejects frames from old generations. The current version allows one frame source at a time. Consumer connections are independently configurable. Replay only goes to the observation branch by default; `SessionCommand.Replay` can explicitly opt in to recording/publishing (the existing UI does not offer these advanced switches).

| Queue | Capacity | Overflow / stop behavior |
| --- | ---: | --- |
| Connection TX | 64 | Reject new commands when full. Discard on disconnect; pending request results are failed by coordinator. |
| BLE notification buffer | 512 | Disconnect on overflow rather than splice a corrupted serial stream. |
| Observation mailbox | 4096 | Drop oldest; count losses. Process accepted work in bounded batches on the coordinator. Discard stale generations; drain on natural replay EOF. |
| PCAP recorder | 1024 | Drop newest and count; detach from graph before closing, drain accepted frames, flush and close document. Failed file I/O is surfaced separately. |
| MQTT ingress | 4096 | Drop newest and count; disk spool worker is separate from network worker. Accepted frames drain to disk on host teardown. |
| Durable MQTT spool | 50,000 records / 32 MiB pending | Evict oldest on capacity limits and periodically reclaim the consumed file prefix even when offline. Acknowledgments remain valid across eviction and compaction. |

Graph counters count received frames before observation overflow. The CTG sequence tracker resets per source generation. Transmitted frames are counted by the control plane, not as received frames. Re-recorded absolute timestamps are preserved; relative firmware timestamps retain existing wrap-aware conversion. MQTT remains QoS 0 with the existing durable, shared spool semantics; a successful socket flush is not a broker delivery acknowledgment. Replay publishing may leave a pending spool at EOF for a later enabled session.

## Lifecycle and user intent

- Activity recreation does not recreate the engine. A StateFlow subscriber immediately receives the current snapshot; capture, recording, and MQTT do not depend on a visible screen.
- `START_NOT_STICKY`; after process death the initial repository state is stopped. Persisted station history is loaded asynchronously; CAM/RF transmission never resumes implicitly.
- The service coordinates on a background HandlerThread; source, recording and publishing work use supervised coroutine scopes and injected dispatcher/clock/transport or storage seams. Transport cancellation closes native USB/GATT resources and rejects late callbacks.
- Service commands are launched from the visible Activity. Foreground promotion reflects connected-device prerequisites, file replay uses dataSync, and CAM additionally requests the location service type. Idle recording is an in-process armed destination, not a foreground workload. Android 15 timeout stops the host. A wake lock is held for active connected capture/replay/CAM rather than idle document selection.
- Stopping a session closes its source, invalidates the frame graph, clears pending TX, disables broker work, and releases foreground resources. Recorder finalization runs off the coordinator and reports its own terminal state. Independent recorder failure does not stop capture/MQTT. Armed recording is not persisted as live work after process death.
- For a reconnect, a new attempt gets its own generation. CAM is disabled on disconnect and requires explicit re-enabling. The existing TX approval requirement is preserved.
- Existing preference keys and station/spool file formats are unchanged. No database migration or backend/firmware update is required by this refactor.

## Deliberate scope and follow-up validation

`SessionEngine` still contains the legacy CAM/SREM control policies, Android notification/location/permission adapters and station persistence coordination. Observation stores run on the coordinator to preserve ordered updates. The Activity still contains firmware flashing/enrollment orchestration and settings persistence. Advanced replay routing is exposed through typed commands only. Service destruction waits for accepted recorder/spool work to finalize; uninterruptible provider or native I/O can delay that teardown. Live status snapshots are in-memory and process-local. UI projections retain compatibility fields such as `BridgeStatus.running` and string status labels.

See `VERIFICATION.md` for checks executed and device validation required before deployment.
