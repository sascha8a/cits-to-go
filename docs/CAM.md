# CAM implementation notes

## Stack

The Android generator produces this complete raw frame:

1. IEEE 802.11 QoS data frame, broadcast destination, TID 3, no FCS.
2. LLC/SNAP with GeoNetworking EtherType `0x8947`.
3. GeoNetworking Basic + Common + SHB headers.
4. BTP-B with destination port 2001 and port-info 0.
5. UPER-encoded CAM Release 1.

The CAM header uses protocol version 2 and CAM message ID 2. A locally
administered MAC/MID and a stable random station ID are stored in app
preferences.

## Privacy identity randomization

Following the practice of vehicle OBU privacy modes, CAM broadcast can rotate
its radio identity on a timer (enabled by default, configurable 1–600 s on the
CAM page):

- Each rotation generates a fresh locally administered random MAC address and
  a fresh random CAM station ID, so neither the link-layer address nor the
  payload station ID links CAMs across rotations.
- The IEEE 802.11 sequence counter and the GeoNetworking GBC sequence ID are
  reseeded to random values with every rotation; a continuing counter ramp
  would otherwise re-identify the station.
- CAM frames now carry an incrementing sequence number (they previously always
  sent zero), and the first rotation happens when broadcast starts, so the
  stored identity is never transmitted while randomization is on.
- After each rotation the next CAM is generated immediately; the rotation
  interval is therefore the maximum lifetime of a broadcast identity.
- Turning the toggle off makes broadcast use the stored identity again.

## Data population

- The position comes from the [GNSS node](GNSS.md), predicted to the generation
  time; with smoothing off it is the latest fix as reported.
- `generationDeltaTime` is the TAI reference-position timestamp modulo
  65,536 ms from the ITS epoch (2004-01-01 UTC), including the five leap
  seconds introduced since that epoch.
- Latitude and longitude use 0.1 microdegree units.
- Altitude uses centimetres.
- Heading uses 0.1 degree and speed uses centimetres per second.
- The confidence fields are 95 % values. Android reports 68 %, so they are
  converted (before 2.74.0 they were copied unchanged and so understated). The
  position accuracy indicator is set only for a 95 % radius of at most 5 m.
- Sensor values unavailable from Android are encoded using their standardized
  unavailable values.
- Vehicle length, width and trailer come from the vehicle profile
  (**Settings → Vehicle Type**, stored per profile; defaults from issue #11,
  e.g. 4.5 × 1.8 m for a passenger car). An empty field sends the
  unavailable value, and pedestrian and cyclist profiles send no length or
  width. Only the cyclist, passenger car and truck profiles have a trailer
  setting (issue #27), the cyclist without "Trailer, included in the
  length"; the other profiles send no trailer, also when one was stored for
  them before.
- The trailer goes into `vehicleLengthConfidenceIndication`: no trailer (0),
  trailer included in the length (1) or trailer of unknown length (2). Without
  a length, a trailer is still sent, as 2 next to the unavailable length 1023,
  since TS 102 894-2 V1.3.1 (A.91, A.92, A.131) defines the two values apart
  and the length of the trailer is then unknown, also when it is set as
  included in the length; this is how a cyclist reports its trailer. Without
  a length and without a trailer, it sends unavailable (4).
- A position older than five seconds, a mock location or an approximate-only
  location is not advertised; CAM broadcast needs the precise location
  permission and waits until a fresh fix is available.
- RSU uses `RSUContainerHighFrequency`; all other selectable station types use
  `BasicVehicleContainerHighFrequency`. The app offers ten vehicle profiles
  (station types 1–8, 10 and 11) on the CAM Broadcast page and in Settings.
  Release 1 does not define pedestrian/cyclist-specific high-frequency CAM
  containers, so these are experimental interoperability modes. Do not treat
  them as a substitute for VAM.

## Generation policy

The UI interval is constrained to 100–1000 ms and acts as the maximum
generation interval. The debug menu replaces that floor with 1 ms, see
[Stress test below the standard](#stress-test-below-the-standard).
The app checks every 100 ms — or every interval, whichever
is shorter — and generates early when a new location differs from the previous
CAM by more than:

- 4 m in position;
- 4 degrees in heading; or
- 0.5 m/s in speed.

This implements the core CAM dynamics triggers. An early generation never closes
a gap of less than 100 ms, so no burst of location changes pushes a station past
the standard rate — the stress-test range below is the one thing that may.
A production ITS station must also integrate the local DCC state and certified
security/authorization services; an Android phone does not expose those
facilities.

### Stress test below the standard

The **Debug menu** in Settings lowers the floor of the CAM interval field from
100 ms to 1 ms — 1000 CAMs per second — to load a receiver, a map, or the TX
path. That range is not standard behaviour: ETSI EN 302 637-2 gives a CAM
station 1 to 10 generations per second. While the field reads below 100 ms the
CAM Broadcast page shows a red card next to it, saying what such an interval
is — explicitly against the standard, most likely an overload for every other
participant in range, and most likely illegal on public roads.

The floor is not a rule of the UI alone. The bridge reads the same preference the
settings page writes and clamps every interval it is handed, from an intent as
well as from storage, so a sub-standard rate cannot start without the debug
menu. Below the standard, the dynamics triggers may close a gap only down to the
interval itself and the broadcaster wakes as often as the interval asks for, so a
stress test sends at its interval and not faster. Switching the menu off returns
the field to 100 ms, and the bridge watches that preference itself: it pulls a
running broadcast back to the standard floor even when the app is mid-recreation
and has not yet learned that the CAM is still on.

The Android TX queue of 64 frames is the practical limit at these rates: at 1 ms
it fills within a few milliseconds, further CAMs are dropped and counted as
failed transmits, and the "TX queue is full" notice repeats once a second rather
than once per CAM. Rates well below 100 ms are best effort in another sense too:
the broadcaster, the status broadcasts and the screen all share the phone's main
thread, so the delivered rate depends on how fast that thread runs.

## Standards and upstream implementation

- ETSI EN 302 637-2 V1.4.1, CAM Basic Service:
  <https://www.etsi.org/deliver/etsi_en/302600_302699/30263702/01.04.01_30/en_30263702v010401v.pdf>
- ETSI TS 102 894-2 V1.2.1, Common Data Dictionary:
  <https://www.etsi.org/deliver/etsi_ts/102800_102899/10289402/01.02.01_60/ts_10289402v010201p.pdf>
- ETSI EN 302 636-4-1 V1.4.1, GeoNetworking:
  <https://www.etsi.org/deliver/etsi_en/302600_302699/3026360401/01.04.01_60/en_3026360401v010401p.pdf>
- ETSI EN 302 636-5-1 V1.2.1, BTP:
  <https://www.etsi.org/deliver/etsi_en/302600_302699/3026360501/01.02.01_60/en_3026360501v010201p.pdf>
- OpenTrafficMap tx-enabled ESP32-C5 firmware:
  <https://codeberg.org/opentrafficmap/its-g5-receiver-firmware_txenabled>

## RF safety

The firmware can emit arbitrary raw frames in the regulated 5.9 GHz ITS band.
Use it only where the operator has explicit authorization, preferably inside a
shielded test environment. A zero TX result means the ESP32 HMAC accepted the
frame; it is not proof of over-the-air delivery or legal authorization.
