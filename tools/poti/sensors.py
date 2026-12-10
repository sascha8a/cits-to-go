import sys, math, statistics as st
from parse import *

def wrap(a): return math.atan2(math.sin(a), math.cos(a))

for path in sys.argv[1:]:
    hdr, gnss, imu, hdg, sat, est = load(path)
    t0 = imu[0][0]
    T = imu[-1][0] - t0
    print("=====", path.split("/")[-1], f"span {T:.0f} s")
    # continuity
    gaps = [(imu[i][0]-t0, imu[i][0]-imu[i-1][0]) for i in range(1, len(imu)) if imu[i][0]-imu[i-1][0] > 0.2]
    dts = [imu[i][0]-imu[i-1][0] for i in range(1, len(imu))]
    print(f"IMU n={len(imu)} rate={len(imu)/T:.1f} Hz  median dt={st.median(dts)*1000:.1f} ms  gaps>0.2s: {len(gaps)} {gaps[:8]}")
    hg = [(hdg[i][0]-t0, hdg[i][0]-hdg[i-1][0]) for i in range(1, len(hdg)) if hdg[i][0]-hdg[i-1][0] > 1.0]
    print(f"HDG n={len(hdg)} rate={len(hdg)/T:.2f} Hz gaps>1s: {len(hg)} {hg[:8]}")
    print("null counts: yaw", sum(1 for x in imu if x[1] is None), "accel", sum(1 for x in imu if x[2] is None))
    accs = [h[2] for h in hdg if h[2] is not None]
    print("compass accuracy deg: min %.1f median %.1f max %.1f" % (min(accs), st.median(accs), max(accs)), " histogram:", {k: sum(1 for a in accs if a == k) for k in sorted(set(round(a) for a in accs))[:10]})

    # per-30s windows: yaw stats, accel stats, compass drift
    print(" win   yaw_mean  yaw_std(deg/s)  |a|_std  step_Hz  step_pow  az_mean  az_std   acc")
    W = 30
    for w0 in range(0, int(T), W):
        ys = [x[1] for x in imu if w0 <= x[0]-t0 < w0+W and x[1] is not None]
        ax = [(x[2], x[3]) for x in imu if w0 <= x[0]-t0 < w0+W and x[2] is not None]
        az = [h[1] for h in hdg if w0 <= h[0]-t0 < w0+W]
        if not ys: continue
        ym = st.mean(ys); ysd = st.pstdev(ys)
        mag = [math.hypot(a, b) for a, b in ax]
        msd = st.pstdev(mag) if len(mag) > 10 else float('nan')
        # dominant frequency of horizontal accel magnitude 0.8-3.5 Hz
        best, bp = float('nan'), 0
        if len(mag) > 100:
            mm = st.mean(mag); xs = [m-mm for m in mag]; n = len(xs); fs = n / W
            for k in range(8, 36):
                f = k/10; c = sum(x*math.cos(2*math.pi*f*i/fs) for i, x in enumerate(xs)); s_ = sum(x*math.sin(2*math.pi*f*i/fs) for i, x in enumerate(xs))
                p = (c*c+s_*s_)/n/n
                if p > bp: bp, best = p, f
        # circular mean of compass
        cm = math.degrees(math.atan2(sum(math.sin(math.radians(a)) for a in az), sum(math.cos(math.radians(a)) for a in az))) % 360 if az else float('nan')
        r = math.hypot(sum(math.sin(math.radians(a)) for a in az), sum(math.cos(math.radians(a)) for a in az))/len(az) if az else 1
        csd = math.degrees(math.sqrt(max(0, -2*math.log(max(r, 1e-9))))) if az else float('nan')
        print(f"{w0:4d}  {math.degrees(ym):8.2f}  {math.degrees(ysd):10.1f}  {msd:8.2f}  {best:6.1f}  {bp:8.3f}  {cm:7.1f}  {csd:6.1f}")
