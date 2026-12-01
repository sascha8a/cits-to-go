# Engine migration

The supplied proposal refers to a migration plan that was not included in the repository archive. This file is the implementation cross-reference for the delivered refactor, rather than a reconstruction of that missing plan.

- Source/consumer graph, session fencing, PCAP and MQTT workers: `engine/`.
- Application command and immutable state boundaries: `data/`.
- MVVM and lifecycle-aware Compose rendering: `ui/MainViewModel.kt`, `MainActivity.kt`.
- Platform service boundary: `bridge/CitsBridgeService.kt`.
- Implementation contracts and remaining migration/validation details: [ARCHITECTURE.md](ARCHITECTURE.md).
- Executed and blocked checks: [VERIFICATION.md](VERIFICATION.md).
