# Refactor verification

## Gradle verification

Run from `android-app`:

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin
```

All four tasks passed for 2.70.2. Unit tests: 542 passed, 19 skipped, 0 failed. Lint: 0 errors, warnings in the baseline only, none new. The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Instrumentation sources compiled; instrumentation was not run on a device.

The unit suite covers transport/replay cancellation, stale events after source replacement, manual versus automatic unplug policy, host lifetime, recorder replacement and failure isolation, MQTT freshness dropping during broker failure and exact queue accounting under concurrent offers, and SREM approval, timeout and out-of-order results. Packet validation uses `tshark`. Lint uses the Compose-compatible engine configured in `gradle.properties`.

The original PCAP captures are local files excluded from Git. Without them, the corresponding tests report skipped. Set `FIELD_PCAP_DIR=/path/to/captures` to require the original named `cits-*.pcap` fixtures, or `EXAMPLE_PCAP_DIR=/path/to/examples` for the separate example-capture suite.

## Integration checklist (not yet executed)

Test on Android 8–15+ as supported by the project, particularly Android 12+ permissions and Android 14/15 foreground service requirements:

1. Start USB capture with and without permission; deny, grant, unplug, replug and replace the receiver during opening; repeat rapidly and rotate the Activity.
2. Enroll BLE using USB, start bonded BLE, revoke permission, disable Bluetooth, disconnect during setup or during traffic, then reconnect.
3. Run capture with PCAP and MQTT together; slow/block the broker and a document provider independently. Inspect queue losses, reconnect state and independent failure behavior.
4. Arm a recording before capture; stop during high traffic; check PCAP validity, timestamps, radiotap, file close and error state on storage failure.
5. Replay PCAP locally through EOF and cancellation; confirm no implicit MQTT forwarding; exercise explicit command-level replay routing to an independent destination and ensure timestamps are preserved.
6. Recreate Activity, navigate between all pages, background/resume, swipe app away, simulate process death and Android dataSync timeout; verify notification, wake-lock, state and no automatic TX resumption.
7. Verify CAM and SREM approval, fresh location prerequisites, TX outcomes, disconnect cancellation and firmware flashing handoff with the real receiver in an authorized test environment.
8. Check station persistence, map and intersection expiry, settings, app updates, firmware selection and enrollment across rotations.

## Reproduction

`./tools/check-engine.sh` is a standalone alternative for the engine scenarios. It requires `kotlinc`, `kotlin`, and a compatible `kotlinx-coroutines-core-jvm.jar` (defaults to the Kotlin installation's `lib` folder; override `COROUTINES_JAR` when necessary).
