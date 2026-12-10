# Position (GNSS)

One `PotiNode` (`gnss/`, the position and timing node; see `POTI.md` for its design) owns every location subscription and serves the Map, Intersection View, Driver View, CAM and
SREM. Nothing else reads Android locations.

## Demand

The node subscribes only while someone holds a lease, at the shortest requested interval: the position pages hold one
at 500 ms while visible, CAM at 100 ms while broadcasting. It uses the fused provider (Android 12+, else GPS) and the
network provider. Play services are not a dependency.

## Estimate

Network fixes are used only when the precise provider has been silent for 5 s. With **Settings → Location → Smooth
position** on (default), the fixes go through a constant-velocity Kalman filter:

- Speed and course measured by the receiver enter as a velocity measurement.
- A fix far outside what is plausible is dropped; three in a row that agree are accepted as a real move.
- The uncertainty is never reported better than the receiver's own. It is widened with fewer than five satellites or a
  weak signal, and when fixes scatter more than their claimed accuracy.
- The heading is held while standing, with growing uncertainty, for up to two minutes.
- Between fixes the position can be predicted for up to 3 s.

With the setting off, each fix is passed through unfiltered and unpredicted. The setting applies immediately and also
changes what CAM and SREM transmit.

## Confidence

Android accuracies are 68 % values; ETSI confidence fields are 95 %. The estimate stores standard deviations and
converts: horizontal radius x 1.62, heading, speed and altitude x 1.96.

## Transmission

CAM and SREM need a precise location permission, a fix measured within the last 5 s, and no mock location. CAM carries
the position predicted to its generation time, which is taken from the fix clock.

## Diagnostics

The **Packet Flow** page shows the PoTi node: status, samples used and rejected, 95 % radius, satellites, filter and
whether the IMU, a recording or a replay is active. With the debug menu enabled, every fix is logged as a
`GNSS provider=...` line and the node offers switches, recording and replay (see `POTI.md`). An exported log then
contains your track.
