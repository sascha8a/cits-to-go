# Driver View

A heading-up, tilted map (55°) of the signalised intersections around you, with a large countdown for the road you
are arriving on. Mount the phone on the dashboard or the handlebar and open **Driver View** in the drawer.

## What it needs

- A location fix (the page asks for location like the Map and Intersection View do).
- A MAPEM for the intersection (lanes and `connectsTo`) and a SPATEM (phase and timing), received over the usual
  sources. Without a SPATEM the page says so instead of guessing.
- The **vehicle profile** from CAM Broadcast decides which lanes are drawn and matched: road vehicles use vehicle
  lanes, tram uses tracked-vehicle lanes, pedestrian uses crosswalks and sidewalks, bicycle uses bike lanes and,
  on an arm without one, its vehicle lanes.

## Map

Every intersection with a current MAPEM is drawn, matched or not, from the same scene (`IntersectionScene`) and lane
styles (`IntersectionStyle`) as the Intersection View. The matched approach has a highlight. 3D buildings and points
of interest of the base map are hidden.

## Screen

- The top holds only the signal: the whole card takes the phase colour (red, green, dark amber, grey when off or
  unknown), with the phase also written out. Colours are the same in the light and dark theme, and nothing blinks.
- Your position is an arrow three quarters of the way down, pointing forward. Without a known heading, or when the
  position is stale, it is a dot.
- Status messages, the distance to the stop line, the intersection name, the compass and the recenter button are at
  the bottom.

## Position

GNSS on a phone is too coarse to tell lanes apart, so:

- The position comes from the [GNSS node](GNSS.md), which filters noise and jumps and holds the heading while standing.
- `ApproachTracker` matches the **arm** you arrive on, not a lane. Another arm has to be clearly better over several
  fixes; nothing changes while you stand.
- While matched, the position is drawn on the middle lane of the arm, the map turns with the road, and the distance
  to the stop line never counts backwards.

## Signals

All directions of the arm are shown side by side, left to right, because your lane is not known. Arrows come from the
MAPEM `maneuver` bits, or from the lane geometry when a road side unit does not send them. Directions that currently
show the same phase and time are one tile.

The countdown uses the SPATEM `TimeMark` fields (tenths of a second in the current hour, see
`intersection/SpatTiming.kt`). For a signal that is not green it counts to the **start of green**: the end of the
last non-green event before the first green event listed, or the end of the current event when only that one is sent.

| SPATEM timing                    | Shown                 |
|----------------------------------|-----------------------|
| `likelyTime`, or min = max       | `12 s`                |
| `minEndTime` and `maxEndTime`    | `8–15 s`              |
| only `minEndTime`                | `at least 12 s`       |
| none, or a SPATEM older than 2 s | no countdown          |

## Reporting a position problem

With the debug menu enabled, every fix is logged. Export the log from **Logs** after the drive; the export then
contains your track. See [GNSS.md](GNSS.md#diagnostics).

## Known limitations

- No speed advice (GLOSA) yet, and no lock-screen notification.
- No dead reckoning of our own, and no snapping to streets between intersections.
- The map needs a data connection for the base map, like the Map page. The lanes and countdown do not.
- The matching thresholds are tested on synthetic tracks only and not yet tuned with recorded drives.
