import sys
from parse import *
for path in sys.argv[1:]:
    hdr, gnss, imu, hdg, sat, est = load(path)
    t0 = imu[0][0]
    print("=====", path.split("/")[-1])
    print(hdr[:140])
    print(f"IMU span {imu[-1][0]-imu[0][0]:.0f} s, first IMU t0, GNSS count {len(gnss)}, SAT {len(sat)}")
    for g in gnss:
        print(f"t={g['t']-t0:7.1f}s {g['prov']:8} hacc={g['hacc']} speed={g['speed']} sacc={g['sacc']} brg={g['bearing']} bacc={g['bacc']} mock={g['mock']} lat={g['lat']:.6f} lon={g['lon']:.6f}")
    for s in sat: print(f"SAT t={s['t']-t0:7.1f}s vis={s['vis']} used={s['used']} cn0={s['cn0']} dual={s['dual']}")
    for e in est: print(f"EST t={e['t']-t0:7.1f}s ok={e['ok']} sigma={e['sigma']} speed={e['speed']} heading={e['heading']} nis={e['nis']}")
