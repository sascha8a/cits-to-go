import sys, math, statistics as st
from parse import *

def wrap(a): return (a + 180) % 360 - 180

for path in sys.argv[1:]:
    hdr, gnss, imu, hdg, sat, est = load(path)
    t0 = imu[0][0]
    # cumulative integrated clockwise yaw (deg)
    cum = [0.0]
    for i in range(1, len(imu)):
        cum.append(cum[-1] + math.degrees(imu[i][1]) * (imu[i][0] - imu[i-1][0]))
    ts = [x[0] for x in imu]
    import bisect
    def cum_at(t):
        i = bisect.bisect_left(ts, t); i = min(i, len(cum)-1); return cum[i]
    print("=====", path.split("/")[-1])
    print("total integrated gyro yaw: %.0f deg over %.0f s (mean %.3f deg/s)" % (cum[-1], ts[-1]-ts[0], cum[-1]/(ts[-1]-ts[0])))
    for W in (2, 5, 10, 20):
        xs, ys = [], []
        for i in range(0, len(hdg)-1):
            # find hdg j about W s later
            j = bisect.bisect_left([h[0] for h in hdg], hdg[i][0] + W)
            if j >= len(hdg): break
            d_az = wrap(hdg[j][1] - hdg[i][1])
            d_g = cum_at(hdg[j][0]) - cum_at(hdg[i][0])
            xs.append(d_g); ys.append(d_az)
        n = len(xs)
        mx, my = st.mean(xs), st.mean(ys)
        sxx = sum((x-mx)**2 for x in xs); sxy = sum((x-mx)*(y-my) for x, y in zip(xs, ys)); syy = sum((y-my)**2 for y in ys)
        slope = sxy/sxx; corr = sxy/math.sqrt(sxx*syy)
        # restrict to windows with substantial turning
        big = [(x, y) for x, y in zip(xs, ys) if abs(x) > 30]
        bs = ""
        if len(big) > 20:
            bx = [b[0] for b in big]; by = [b[1] for b in big]
            sgn = sum(1 for x, y in big if x*y > 0)/len(big)
            bm = sum(bx)/len(bx); bsl = sum(x*y for x, y in big)/sum(x*x for x in bx)
            bs = f" | |dgyro|>30deg: n={len(big)} same-sign={sgn:.2f} slope(0-intercept)={bsl:.2f}"
        print(f"window {W:2d}s: n={n} slope(compass vs gyro)={slope:.2f} corr={corr:.2f}{bs}")
