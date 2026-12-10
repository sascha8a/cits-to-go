# Android engine — implementation notes (2.69.0)

Refactor of repository snapshot `70260accbe1c328c4ba7fa8e838192acb66cfed7`, based on the supplied Android engine proposal. The existing app module, Compose screens, CTG wire protocol, radio adapters, ITS codecs, MQTT topics, and persisted preference formats remain in place. No firmware or non-Android source was changed.

## Ownership and dependencies

```mermaid
flowchart TD
  A[Activity: platform requests] --> VM[Feature ViewModels]
  VM -->|typed SessionCommand| R[SessionRepository]
  R --> H[Android service host]
  H --> E[SessionEngine: serialized coordinator]
  E --> U[ConnectionNode: USB / BLE]
  E --> P[ReplayNode: PCAP]
  U --> G[FrameGraph: session fence + fan-out]
  P --> G
  G -->|bounded FIFO| W[RecorderNode]
  G -->|bounded FIFO| M[MqttPublisherNode]
  M --> N[MQTT network worker]
  G -->|bounded mailbox| D[ObservationDecoder]
  D --> T[StationStoreNode]
  D --> I[IntersectionStoreNode]
  D --> L[MapStoreNode]
  T --> E
  I --> E
  L --> E
  E -->|immutable SessionSnapshot| R
  R -->|StateFlow / feature flows| VM
  VM -->|Screen-specific StateFlows| C[Compose routes]
```

| Package / class | Responsibility |
| --- | --- |
| `service/CitsBridgeService` | Android lifecycle, command decoding and foreground-service hosting. No packet processing or UI-state reconstruction. |
| `engine/SessionEngine` | Serializes commands and node events, chooses routing and retry behavior, owns the shared TX queue, and commits a typed `SessionSnapshot`. Each service instance has a distinct Handler; `SessionRunQueue` orders service runs across suspended startup and teardown. |
| `transport/AndroidSessionTransports`, `pcap/AndroidPcapDocuments` | Own Android USB events and permission requests, and document-provider calls. The engine receives typed USB events and replay/recorder workers open document streams. |
| `engine/StationHistoryWriter`, `data/StationHistoryStorage` | Restore history before session commands run, and encode and write detached checkpoints on an I/O worker. One pending checkpoint can be replaced by a newer complete one; the active write always precedes it. |
| `data/SourceLifecycle` | Models the exclusive source choice and its typed transitions. A live intent survives an individual USB/BLE attempt. Attempt and replay generation IDs reject late transitions. |
| `engine/ConnectionNode` | One USB/BLE attempt, transport lifetime, one CTG parser, reader and ordered TX worker. A closed attempt is never reused. |
| `engine/ReplayNode` | PCAP input ownership, recorded timestamps/radio metadata, playback timing and EOF/failure notification. |
| `engine/FrameGraph` | Source generation fence and typed nonblocking fan-out. Successful local TX can go to recorder/MQTT, not the received-observation stores. |
| `engine/RecorderNode` | Asynchronous document creation/open, ordered frame writing, periodic flush, and finalization. A replacement waits for the previous writer to close before opening its destination. |
| `engine/MqttPublisherNode` | Real-time publish worker with freshness dropping, bounded drop-oldest enqueue, retry/backoff, client ownership and error/counter state. |
| `engine/CamController`, `SremController` | Own CAM scheduling (with a position lease) and SREM request/response lifecycle. Both hand off through the coordinator's connection-scoped, approval-checked TX path. |
| `gnss/PotiNode`, `LocationSource` and `MotionSource` (`AndroidLocationSource`, `AndroidMotionSource`, `ReplaySource`), `PositionFilter` (`GnssEstimator`, `EkfFilter`) | The only source of position, application-scoped on its own thread. Consumers take a lease through `PositionFeed` and read `GnssState`; `AndroidLocationSource` is the only code touching `Location`, and a `ReplaySource` can stand in for it, and the estimator is pure Kotlin. See `docs/GNSS.md` and `docs/POTI.md`. |
| `engine/HostPolicy`, `service/ForegroundResources` | Derive and apply foreground service type, wake lock, and service retention. Finalizing recording can keep the service alive after the source stops. |
| `engine/NodeProbe`, `QueueMeter`, `PipelineAssembler`, `data/PipelineState` | Each node reports a `PipelineNodeState` (phase, accepted/emitted/dropped, queue gauges). `QueueMeter` counts depth and the high-water mark for Channels, which cannot report their size. The pure `PipelineAssembler` maps the sampled probes, graph flow counts and firmware statistics onto the fixed topology that `SessionSnapshot.pipeline` publishes. The decoder and stores run synchronously after the mailbox, so they are reported as *stages* of the Observations node, not as graph nodes: `StageMeter` records calls, failures and `System.nanoTime` cost per step on the coordinator, and `ObservationMetrics` adds per-ITS-message-type counts. |
| `ui/pipeline/PipelineViewModel`, `PipelineRateTracker`, `PipelinePage` | The Packet Flow page. Rates come from differences between snapshot counters over a 3 s window in the ViewModel. Collection stops 5 s after the page leaves the screen. |
| `engine/ObservationDecoder`, `ObservationStoreNodes` | Decode once, deliver typed observations independently to station, intersection and map stores. |
| `data/SessionRepository` | Application-owned read-only session StateFlow, feature-specific flows and command API; rejects updates from a replaced service owner. |
| `data/SessionIntentCodec` | Android Intent adapter for service launch; no Intent or broadcast-based feature state in the ViewModel. |
| `ui/ShellViewModel`, `ui/home/ConnectionViewModel`, `ui/stations/StationsViewModel`, `ui/cam/CamViewModel`, `ui/intersection/IntersectionViewModel`, `ui/map/MapViewModel`, `ui/settings/SettingsViewModel` | One ViewModel per feature turns screen actions into typed session commands and projects that screen's state. The shell owns theme, page visibility, the TX approval prompt (`ui/approval/ShakeGate`) and the snackbar; `ConnectionViewModel` owns USB devices, the packet source and `PermissionContinuations`. All are created with the Activity and listed in `CitsScreenModels`. |
| `data/UiPreferencesStore`, `CitsApplication.devicePosition`, `ui/StatusMessages` | Application-scoped state shared by several screens: persisted preferences (written through to `AppSettings`), the node's estimate as the screens show it, and one-shot status messages (also fed by engine errors). |
| `ui/intersection/IntersectionViewPage`, `IntersectionRequestPresentation`, `IntersectionViewport` | The page owns selection; request readiness is derived from the current fix, clock and selected movement. Canvas drawing and tap resolution share projected MAPEM connectors. |
| `livemap/MapPresentation`, `ui/map/MapLibreSurface` | The map derives marker and detail state on a worker while the page is resumed. The surface owns MapLibre lifecycle, style listeners, cameras and source updates; feature collections are prepared off the UI thread. |
| `ui/flashing/FirmwareViewModel`, `ui/settings/EnrollmentViewModel` | Own device maintenance workflows and I/O across Activity recreation. The Activity launches Android grants and returns the results; USB grants are matched to a pending device and request. |
| `MainActivity` | Hosts Compose and adapts Android permission prompts, document pickers, USB inventory, sensors, and window flags. `UsbPermissionViewModel` buffers system USB results until a resumed Activity can handle them. |
| `ui/home/ReceiverAccess` | Decides who may use the receiver (capture, Bluetooth enrollment, flashing) and which USB or Bluetooth prompt comes next. Plain Kotlin over `PermissionContinuations`; the Activity supplies device data and carries out the decisions through `ReceiverAccess.Platform`. |

## Data and queue contracts

An `EngineFrame` contains a `SourceSession` generation/source, the original `CitsPacket`, observation wall time, and direction. The producer transfers ownership of the payload; all downstream users must treat the byte array as read-only. The graph rejects frames from old generations. The current version allows one frame source at a time. Consumer connections are independently configurable. Replay only goes to the observation branch by default; `SessionCommand.Replay` can explicitly opt in to recording/publishing (the existing UI does not offer these advanced switches).

| Queue | Capacity | Overflow / stop behavior |
| --- | ---: | --- |
| Connection TX | 64 | Reject new commands when full. Discard on disconnect; pending request results are failed by coordinator. |
| BLE notification buffer | 512 | Disconnect on overflow rather than splice a corrupted serial stream. |
| Observation mailbox | 4096 | Drop oldest; count losses. Process accepted work in bounded batches on the coordinator. Discard stale generations; drain on natural replay EOF. |
| PCAP recorder | 1024 | Drop newest and count; detach from graph before closing, drain accepted frames, flush and close document. Failed file I/O is surfaced separately. |
| MQTT ingress | 4096 | Drop oldest and count. Frames older than 2 s are dropped at publish time instead of published, so a broker returning after an outage receives only fresh traffic; a disabled publisher sheds its queue. |

Each queue's overflow behaviour is a typed `OverflowPolicy` and is reported in its `QueueGauge`.

Graph counters count received frames before observation overflow. The CTG sequence tracker resets per source generation. Transmitted frames are counted by the control plane, not as received frames. Re-recorded absolute timestamps are preserved; relative firmware timestamps retain existing wrap-aware conversion. MQTT remains QoS 0 with real-time-only semantics: a successful socket flush is not a broker delivery acknowledgment, and a failed batch is dropped rather than retried. Replay publishing stamps frames with the replay wall clock, so replayed packets publish while they are fresh.

## Lifecycle and user intent

- Activity recreation does not recreate the engine. A StateFlow subscriber immediately receives the current snapshot; capture, recording, and MQTT do not depend on a visible screen.
- `START_NOT_STICKY`; after process death the initial repository state is stopped. Persisted station history is loaded asynchronously; CAM/RF transmission never resumes implicitly.
- The service coordinates on a background HandlerThread; source, recording and publishing work use supervised coroutine scopes and injected dispatcher/clock/transport or storage seams. Transport cancellation closes native USB/GATT resources and rejects late callbacks.
- Service commands are launched from the visible Activity. Foreground promotion reflects connected-device prerequisites, file replay uses dataSync, and CAM additionally requests the location service type. Idle recording is an in-process armed destination, not a foreground workload. Android 15 timeout stops the host. A wake lock is held for active connected capture/replay/CAM rather than idle document selection.
- Stopping a session closes its source, invalidates the frame graph, clears pending TX, disables broker work, and releases foreground resources. Recorder finalization runs off the coordinator and reports its own terminal state. Independent recorder failure does not stop capture/MQTT. Armed recording is not persisted as live work after process death.
- Closing a USB or BLE attempt fences it immediately. Native close runs on a worker; replacement attempts and the device-maintenance handoff wait for it to release the receiver.
- For a reconnect, a new attempt gets its own generation. CAM is disabled on disconnect and requires explicit re-enabling. The existing TX approval requirement is preserved.
- Existing preference keys and station-history file formats are unchanged. No database migration or backend/firmware update is required by this refactor. A first start deletes the pre-2.69 MQTT spool file and cursor, which are no longer read.

### Session state and publication

- `SessionRuntime` separates source lifecycle, recording, publisher state, capture metrics, TX and SREM. An armed destination, a current recorder and prior writers still finalizing can coexist. MQTT forwarding policy, broker connection, and queued backlog are separate fields.
- Worker phases are observable through read-only `StateFlow` values. Recorder, broker and CAM phase changes wake the coordinator to publish. One-shot outcomes that change routing, such as a transport ready event or replay EOF, still go through explicit callbacks with ownership checks. A conflated flow is not used as a queue of events.
- Each commit reads the authoritative source and its current worker identities on the coordinator before publishing a single repository snapshot. Packet counters and feature data are sampled or batched. Compose renders from the typed snapshot without parsing display labels.
- Node probes are read only at publish time, at the existing at most 100 ms / 2 s cadence, never per packet. Sampling a queue starts a new high-water window. The pipeline snapshot lives beside `SessionRuntime`, not inside it, because its sample time changes on every commit and would defeat runtime de-duplication. Phase enums implement `NodePhase`, so each one declares its common `NodeStatus` once.

## Deliberate scope and follow-up validation

Observation stores run on the coordinator to preserve ordered updates. The coordinator copies a station-history checkpoint without serializing it; JSON encoding and the durable write happen on the history worker. `AppSettings` owns the persisted preference schema. Advanced replay routing is exposed through typed commands only. A replacement service waits for the old run to flush history and recorder work before restoring shared files; uninterruptible provider or native I/O can delay that handoff without blocking the coordinator thread. Live session snapshots are in-memory and process-local.

See `VERIFICATION.md` for checks executed and device validation required before deployment.
