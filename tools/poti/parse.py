import sys, math, statistics as st

def load(path):
    gnss, imu, hdg, sat, est, hdr = [], [], [], [], [], None
    for line in open(path):
        line = line.rstrip("\n")
        if line.startswith("POTI"):
            hdr = line; continue
        tag, _, rest = line.partition(" ")
        kv = dict(p.split("=", 1) for p in rest.split(" ") if "=" in p)
        def f(k):
            v = kv.get(k)
            return None if v in (None, "null") else float(v)
        e = int(kv["elapsed"]) / 1e9
        if tag == "GNSS": gnss.append(dict(t=e, prov=kv["provider"], lat=f("lat"), lon=f("lon"), hacc=f("hacc"), speed=f("speed"), sacc=f("sacc"), bearing=f("bearing"), bacc=f("bacc"), utc=int(kv["utc"]), mock=kv["mock"]))
        elif tag == "IMU": imu.append((e, f("yaw"), f("ae"), f("an")))
        elif tag == "HDG": hdg.append((e, f("az"), f("acc")))
        elif tag == "SAT": sat.append(dict(t=e, vis=int(kv["visible"]), used=int(kv["used"]), cn0=f("cn0"), dual=kv["dual"]))
        elif tag == "EST": est.append(dict(t=e, ok=kv["accepted"] == "true", lat=f("lat"), lon=f("lon"), sigma=f("sigma"), speed=f("speed"), heading=f("heading"), nis=f("nis")))
    return hdr, gnss, imu, hdg, sat, est

def metres(lat0, lon0, lat, lon):
    return ((lon - lon0) * 111320 * math.cos(math.radians(lat0)), (lat - lat0) * 111320)
