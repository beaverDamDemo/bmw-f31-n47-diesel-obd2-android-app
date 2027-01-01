/* Derived ride data: GPS distance, value ranges and summary stats for any time range. */
const RideStats = (() => {
  /** Columns that are bookkeeping, not values worth charting or colouring by. */
  const NON_VALUES = new Set(["t_ms", "t_s", "lat", "lon", "gps_acc_m"]);
  const MAX_GPS_ACC_M = 50;   // ignore fixes worse than this for distance
  const MAX_SPEED_MS = 90;    // ~320 km/h: anything faster between fixes is a GPS jump
  const MAX_DT_S = 5;         // longer gaps are not integrated (fuel) – the app wasn't sampling

  function haversineM(lat1, lon1, lat2, lon2) {
    const R = 6371000, rad = Math.PI / 180;
    const dLat = (lat2 - lat1) * rad, dLon = (lon2 - lon1) * rad;
    const a = Math.sin(dLat / 2) ** 2 +
      Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.asin(Math.sqrt(a));
  }

  /** Rides from before app v0.21.1 have rpm per km/h; shown as km/h per 1000 rpm like newer ones. */
  function speedPer1000(ride) {
    const OLD = "rpm_per_kmh", NEW = "kmh_per_1000";
    const src = ride.cols[OLD];
    if (!src || ride.cols[NEW]) return;
    ride.cols[NEW] = src.map((v) => (v > 0 ? 1000 / v : null));
    delete ride.cols[OLD];
    ride.columns = ride.columns.map((c) => (c === OLD ? NEW : c));
    delete ride.docs[OLD];
    ride.docs[NEW] = {
      key: NEW, name: "Speed per 1000 rpm", unit: "km/h",
      description: "How fast the car goes at 1000 rpm in the gear it is in. A fixed number in each gear (higher = higher gear).",
      source: "Calculated from RPM and speed",
    };
  }

  /** Adds ride.gps (indices with a usable fix), ride.distM (cumulative metres) and ride.valueKeys. */
  function prepare(ride) {
    speedPer1000(ride);
    const { n, t, cols } = ride;
    const lat = cols.lat || [], lon = cols.lon || [], acc = cols.gps_acc_m || [];
    const gps = [];
    const distM = new Array(n);
    let d = 0, last = -1;
    for (let i = 0; i < n; i++) {
      if (lat[i] != null && lon[i] != null) {
        gps.push(i);
        const good = acc[i] == null || acc[i] <= MAX_GPS_ACC_M;
        if (good) {
          if (last >= 0) {
            const step = haversineM(lat[last], lon[last], lat[i], lon[i]);
            const dt = Math.max(t[i] - t[last], 0.001);
            if (step / dt <= MAX_SPEED_MS) d += step;
          }
          last = i;
        }
      }
      distM[i] = d;
    }
    ride.gps = gps;
    ride.distM = distM;
    ride.valueKeys = ride.columns.filter(
      (c) => c in cols && !NON_VALUES.has(c) && cols[c].some((v) => v != null),
    );
    ride.trackM = track(ride);
    RideFuel.apply(ride);
    return ride;
  }

  /**
   * Distance driven up to each sample, for lining up two rides: the car's speed integrated over
   * time (works in tunnels and without GPS), else the GPS distance.
   */
  function track(ride) {
    const { n, t, cols } = ride;
    const v = cols.speed?.some((x) => x != null) ? cols.speed : cols.gps_speed_kmh;
    if (!v || !v.some((x) => x != null)) return ride.gps.length ? ride.distM : null;
    const out = new Array(n).fill(0);
    for (let i = 1; i < n; i++) {
      const dt = Math.min(Math.max(t[i] - t[i - 1], 0), MAX_DT_S);
      const s = v[i] ?? v[i - 1] ?? 0;
      out[i] = out[i - 1] + (s / 3.6) * dt;
    }
    return out;
  }

  function range(arr, i0, i1) {
    let min = Infinity, max = -Infinity, sum = 0, cnt = 0;
    for (let i = i0; i <= i1; i++) {
      const v = arr[i];
      if (v == null) continue;
      if (v < min) min = v;
      if (v > max) max = v;
      sum += v; cnt++;
    }
    return cnt ? { min, max, avg: sum / cnt } : null;
  }

  /** Fuel flow column: the car's own (diesel, some petrol) the app's calculation from air flow (petrol), or this site's estimate. */
  function fuelKey(ride) {
    return ["fuel_rate", "fuel_calc", RideFuel.KEY].find((k) => ride.valueKeys.includes(k)) || null;
  }

  /** Fuel in litres from the L/h rate, integrated over time. */
  function fuelL(ride, i0, i1) {
    const key = fuelKey(ride);
    if (!key) return null;
    const rate = ride.cols[key];
    let l = 0;
    for (let i = i0 + 1; i <= i1; i++) {
      const dt = ride.t[i] - ride.t[i - 1];
      const r = rate[i - 1];
      if (r != null && dt > 0 && dt <= MAX_DT_S) l += (r * dt) / 3600;
    }
    return l;
  }

  /** Summary for samples i0..i1 (inclusive). Missing values come back as null. */
  function summary(ride, i0, i1) {
    const c = ride.cols;
    const has = (k) => ride.valueKeys.includes(k);
    const durationS = ride.t[i1] - ride.t[i0];
    const distKm = ride.gps.length ? (ride.distM[i1] - ride.distM[i0]) / 1000
      : ride.trackM ? (ride.trackM[i1] - ride.trackM[i0]) / 1000 : null;
    const speedKey = has("speed") ? "speed" : has("gps_speed_kmh") ? "gps_speed_kmh" : null;
    const fuel = fuelL(ride, i0, i1);
    return {
      durationS,
      distKm,
      avgKmh: distKm != null && durationS > 0 ? distKm / (durationS / 3600) : null,
      maxKmh: speedKey ? range(c[speedKey], i0, i1)?.max ?? null : null,
      fuelL: fuel,
      fuelEst: fuel != null && fuelKey(ride) === RideFuel.KEY,
      l100: fuel != null && distKm > 0.5 ? (fuel / distKm) * 100 : null,
      maxBoost: has("boost") ? range(c.boost, i0, i1)?.max ?? null : null,
      maxRpm: has("rpm") ? range(c.rpm, i0, i1)?.max ?? null : null,
      maxEgt: has("egt") ? range(c.egt, i0, i1)?.max ?? null : null,
      coolant: has("coolant") ? range(c.coolant, i0, i1) : null,
    };
  }

  /** Index of the last sample with t <= time (binary search; t is sorted). */
  function indexAt(ride, time) {
    const t = ride.t;
    let lo = 0, hi = t.length - 1;
    if (time <= t[0]) return 0;
    if (time >= t[hi]) return hi;
    while (hi - lo > 1) {
      const mid = (lo + hi) >> 1;
      if (t[mid] <= time) lo = mid; else hi = mid;
    }
    return time - t[lo] < t[hi] - time ? lo : hi;
  }

  return { prepare, summary, range, indexAt, fuelL, fuelKey };
})();
