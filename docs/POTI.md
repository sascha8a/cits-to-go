# PoTi: the position and timing node

`PotiNode` (`android-app/.../gnss/`) is the one place that estimates where the device is. The Map, Intersection View,
Driver View, CAM and SREM read its estimate through `PositionFeed` (`GnssState.estimate`, a `GnssEstimate`); nothing
else reads Android locations or sensors. `GNSS.md` describes demand, confidence and transmission rules, which have not
changed.

## Structure

```
 LocationSource ──┐                          ┌─ ConstantVelocityFilter (GnssEstimator)
 (phone fixes,    ├─ PositionMeasurement ──► PotiNode ─ PositionFilter ─┤
  ReplaySource)   │   GnssSample / ImuSample │                          └─ EkfFilter
 MotionSource ────┘   HeadingSample /        └─► GnssState: estimate + PotiDebug
 (gyro, accel,        SatelliteSample             │          (poses, trail, diagnostics)
  rotation vector)                                └─► PotiRecorder (the measurements as they arrive)
```

- **Sources** are interfaces with an injected clock, so tests and replay substitute them: `LocationSource`
  (`AndroidLocationSource`, `ReplaySource`) and `MotionSource` (`AndroidMotionSource`). A future external receiver (NMEA
  over Bluetooth or USB) is another `LocationSource` that sets `GnssSample.fixType`.
- **Filters** implement `PositionFilter` (`onFix`, `onImu`, `onHeading`, `advance`, `diagnostics`). Add a filter by
  implementing it and listing it in `FilterKind`; the node creates, resets and configures filters and re-feeds the last
  fix when the choice changes.
- **`OutlierGate`** is shared: a normalised-innovation (chi-square, 99.9 %) test per update, scalable and switchable,
  plus the rule that three agreeing rejected fixes are believed (a long tunnel, a ferry).
- **`MotionGeometry`** is the pure maths from sensor values to world-frame yaw rate, acceleration and compass direction.

## Filters

**Constant velocity** is the filter the app has used since the GNSS node was added (see `GNSS.md`). It is the default.

**EKF** (`EkfFilter`, selectable in the debug menu) has the state east, north, speed, device yaw, gyroscope bias and
misalignment. The **direction of travel is `yaw - misalignment`**: the compass and gyroscope say where the phone points,
the misalignment (which also absorbs the magnetic declination) says how that relates to where it is going.

- Prediction: the gyroscope turns the yaw, the speed moves the position along the direction of travel. The accelerometer
  can change the speed (off by default). Between fixes the node publishes the carried-forward estimate every 100 ms.
- Position, Doppler speed and the compass update the state; each update is gated.
- The direction of travel is measured by the receiver's course (from 0.8 m/s carried, 1.5 m/s mounted, when it reports a
  course accuracy; otherwise from 2 m/s), by the line between fixes over at least 30 m without a turn
  (`DisplacementCourse`), and for a carried phone by the steps (`WalkingAxis`): the principal axis of the horizontal
  acceleration over 2 s. Steps are used only below 3 m/s, so a bus's vibration is not mistaken for a gait. That axis cannot tell forward from backward, so it only refines a heading that is already
  known to within 60 degrees.
- **Phone placement** (asked in the Driver View, changeable under Settings -> Vehicle Type): *Mounted* holds the
  misalignment almost constant and ignores steps. *Carried* lets it drift, uses the steps, and while the Driver View is
  open takes the phone's forward axis as a rough direction of travel.
- **Re-orientation** (`PoseTracker`, from gravity in the phone's frame): when the phone is taken out or put back, the
  direction of travel from just before is kept and the new misalignment derived from it.
- A heading is dropped after 60 s without any samples, and reported only up to 90 degrees standard deviation; the app
  draws it only up to 45 degrees (`GnssEstimate.headingUsable`).

Pedestrian heading follows the approach of Deng et al., Sensors 2015 (PMC4610524) and 2016 (PMC4883368). Google's Fused
Orientation Provider was not used: it needs Play services, works only in the foreground and gives the phone's direction,
not the walking direction.

## Recording in the background

While a recording runs, the foreground service carries the `location` type and a wake lock. Without them Android
withholds fixes once the screen is off. It has to be started from the visible app; the notification's Stop action ends
the recording.

Why not raw measurements yet: Android pseudoranges are noisy, with clock discontinuities and no reliable carrier phase,
which is why tightly coupled GNSS/INS filters are hard on phones and why the Smartphone Decimeter Challenge winners
used factor-graph optimisation and offline processing. The filter interface leaves room for that.

## Debug tools

With the debug menu enabled, **Debug → Position (PoTi)** offers:

- **Switches** for the filter (EKF or constant velocity), each fusion part (gyroscope, accelerometer, compass, GNSS
  course, walking direction, GNSS speed), the outlier gate and its threshold, and each source (fused, GPS, network, mock). They apply live
  and are stored; with the debug menu off the defaults apply. "Raw" is **Settings → Location → Smooth position**.
- **The Map** draws the node's poses: orange raw fixes, grey network fixes, red rejected fixes, blue the filtered
  position, as large dots for the latest and small dots for the last minute. Around the latest poses: a ring at the
  95 % accuracy the app would report (for raw fixes the receiver's own accuracy, which is circular because Android gives
  no direction), a wedge for the heading with its 95 % width, and for the filtered pose a dashed ellipse of the
  filter's own 95 % covariance. The ring of the filtered pose is the conservative value that is transmitted (never
  better than the receiver's accuracy); the dashed ellipse is the pure filter covariance, which the EKF can elongate,
  for example along the direction of travel. The constant-velocity filter's ellipse is a circle.
- **Recording** writes everything the node receives to `files/poti/poti-<time>.log`, a line format that extends the
  `GNSS provider=...` log line (`POTI 2` header, `GNSS`, `IMU`, `HDG`, `SAT`, `CTX` measurement lines, `OPT` option changes,
  `EST` filter results, `SRC` location subscriptions and a `STATE` line every second). Writing is on its own thread; if the disk is slow lines are dropped and counted. A recording
  holds the position node active while it runs. It contains your location track, stays on the phone and is only
  exported by you (**Export latest recording**).
- **Replay** plays the latest recording into the node at ×1 or ×10 in place of the live sensors, so the same drive can
  be tried with different switches. Replayed fixes are marked as mock locations and the state says it is replaying, so
  nothing replayed is ever transmitted.

Tuning loop: record a drive, replay it with the switches changed, compare the filtered and raw poses on the map; or
parse the file in a JVM test (`PotiLog.parseAll`) and drive a filter directly, as `PotiReplayTest` does.
`PotiRecordingCheck` does that for the files named by `POTI_RECORDING`, and `tools/poti/*.py` summarise a recording
(fixes, sensor continuity, gyroscope against compass, travel direction).

## RTK and external receivers

Prepared, not implemented. A receiver that reports its fix quality sets `GnssSample.fixType` (DGNSS, RTK float, RTK
fixed), which reaches `GnssEstimate.fixType` and the Packet Flow page. Two routes exist:

1. A bridge app (GNSS Master, Lefebure NTRIP Client) feeds an external receiver's position to Android as a mock
   location. This works as soon as mock fixes are accepted, but CAM and SREM refuse mock fixes (`transmittable`), so
   transmitting RTK positions this way needs a deliberate opt-in that does not exist yet.
2. A `LocationSource` that reads NMEA from the receiver directly (the `transport/` serial and BLE code can be reused)
   and an NTRIP client for corrections. It would also need a source priority in the node, preferring a fresh external
   fix over the phone's.

## Research

- Raw GNSS measurements are mandatory on Android 10 and later: <https://developer.android.com/guide/topics/sensors/gnss>
- Tightly coupled GNSS/INS on Android is hard (clock discontinuities, multipath, cycle slips); top challenge teams
  saw little EKF benefit: <https://navi.ion.org/content/navi/73/1/navi.748.full.pdf>
- Denoising Android raw GNSS (EKF, moving-horizon estimation, RTS smoother; the smoother did best, but it is offline):
  <https://arxiv.org/abs/2309.08936>
- Open-source factor-graph optimisation for GNSS and IMU on smartphones: <https://arxiv.org/pdf/2502.08158>
- Smartphone IMUs in a 15-state Kalman filter: <https://doi.org/10.1109/ACCESS.2019.2956239>
- Outlier handling in harsh GNSS conditions (chi-square tests, heavy-tailed noise): <https://doi.org/10.3390/S131115221>,
  two-stage rejection for graph-based fusion <https://arxiv.org/html/2510.00524v1>
- RTK through mock location: <https://docs.emlid.com/reachrx/integration/mock-location/>

These were read as search summaries, not in full. No source gave validated NIS thresholds for phone GNSS, so the gate
defaults are conventional (99.9 % chi-square) and meant to be tuned on recordings.

## Not done yet

- The EKF is not the default: the heading model is tested on synthetic data and two short pocket walks with very few
  fixes. Record a walk with pickups and street crossings, and a mounted ride, before tuning its thresholds.
- No step-length dead reckoning, and forward and backward are not told apart from the steps alone.
- The Driver View does not draw the debug poses (the Map does).
- The timing half (GNSS time versus system clock, with uncertainty) is not implemented; CAM still takes the fix time.
- No external receiver, NMEA parser or NTRIP client.
