import sys, math, statistics as st
from parse import *

def bearing(lat0, lon0, lat1, lon1):
    e, n = metres(lat0, lon0, lat1, lon1)
    return (math.degrees(math.atan2(e, n)) + 360) % 360, math.hypot(e, n)

def circmean(vals):
    return math.degrees(math.atan2(sum(math.sin(math.radians(v)) for v in vals), sum(math.cos(math.radians(v)) for v in vals))) % 360

for path in sys.argv[1:]:
    hdr, gnss, imu, hdg, sat, est = load(path)
    t0 = imu[0][0]
    print("=====", path.split("/")[-1])
    fixes = [g for g in gnss if g["t"] >= t0 - 1]
    # dedupe identical position pairs
    uniq = []
    for g in fixes:
        if uniq and abs(g["lat"]-uniq[-1]["lat"]) < 1e-9 and abs(g["lon"]-uniq[-1]["lon"]) < 1e-9: continue
        uniq.append(g)
    print("segments between distinct fixes (>30 m): travel bearing, distance, speed, compass circular mean, EST heading at segment end")
    for a, b in zip(uniq, uniq[1:]):
        brg, d = bearing(a["lat"], a["lon"], b["lat"], b["lon"])
        dt = b["t"] - a["t"]
        if d < 30 or dt < 5: continue
        comp = circmean([h[1] for h in hdg if a["t"] <= h[0] <= b["t"]]) if any(a["t"] <= h[0] <= b["t"] for h in hdg) else float('nan')
        e = min(est, key=lambda x: abs(x["t"] - b["t"]))
        err = ((e["heading"] - brg + 180) % 360 - 180) if e["heading"] is not None else float('nan')
        print(f" t={a['t']-t0:6.1f}->{b['t']-t0:6.1f}s  travel={brg:5.1f} deg  {d:6.1f} m in {dt:5.1f}s = {d/dt:4.2f} m/s  compass={comp:5.1f}  EKF heading={e['heading']}  error={err:6.1f}")
    a, b = uniq[0], uniq[-1]
    brg, d = bearing(a["lat"], a["lon"], b["lat"], b["lon"])
    print(f"overall: {d:.0f} m straight line, bearing {brg:.0f} deg, in {b['t']-a['t']:.0f} s")
