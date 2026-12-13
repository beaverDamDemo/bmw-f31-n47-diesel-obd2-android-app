/*
 * What the app finds inside a ride, worked out again from the CSV:
 * - climbs: same rules as the app's ClimbDetector.kt (≥ 30 m up, ≥ 500 m long, ≥ 3 % average),
 *   from the phone barometer (phone_alt) or else GPS altitude, as a function of distance driven;
 * - gear changes: rows with gear_shift = 1 (up) or -1 (down);
 * - DPF regenerations (diesel): DPF temperature ≥ 500 °C for at least 30 s.
 */
const RideFindings = (() => {
  const MIN_GAIN_M = 30, MIN_LENGTH_M = 500, MIN_GRADE_PCT = 3, STEP_M = 10;
  const TRIM_GRADE_PCT = 1.5, TRIM_WINDOW_M = 100, MAX_GPS_ACC_M = 25, STOPPED_KMH = 5;
  const TUNING = { baro: { half: 40, hyst: 4 }, gps: { half: 120, hyst: 8 } };

  function speedAt(c, i) {
    const v = c.speed?.[i];
    return v != null ? v : c.gps_speed_kmh?.[i] ?? null;
  }

  function movingAverage(x, half) {
    const out = new Array(x.length);
    let sum = 0, cnt = 0, lo = 0, hi = -1;
    for (let i = 0; i < x.length; i++) {
      const wantHi = Math.min(x.length - 1, i + half);
      while (hi < wantHi) { hi++; if (!Number.isNaN(x[hi])) { sum += x[hi]; cnt++; } }
      const wantLo = Math.max(0, i - half);
      while (lo < wantLo) { if (!Number.isNaN(x[lo])) { sum -= x[lo]; cnt--; } lo++; }
      out[i] = cnt > 0 ? sum / cnt : NaN;
    }
    return out;
  }

  /** (valley, peak) index pairs of every rise of at least h, ending once it drops h below its top. */
  function risingSegments(alt, h) {
    const out = [];
    let climbing = false, minIdx = -1, maxIdx = -1;
    for (let i = 0; i < alt.length; i++) {
      const v = alt[i];
      if (Number.isNaN(v)) continue;
      if (!climbing) {
        if (minIdx < 0 || v < alt[minIdx]) minIdx = i;
        if (v - alt[minIdx] >= h) { climbing = true; maxIdx = i; }
      } else {
        if (v > alt[maxIdx]) maxIdx = i;
        if (alt[maxIdx] - v >= h) { out.push([minIdx, maxIdx]); climbing = false; minIdx = i; }
      }
    }
    if (climbing) out.push([minIdx, maxIdx]);
    return out;
  }

  /** Climbs as sample ranges with their numbers, or [] when the ride has no usable altitude. */
  function climbs(ride) {
    const { n, t, cols: c } = ride;
    if (n < 2) return { source: null, list: [] };
    const count = (k) => (c[k] ? c[k].reduce((a, v) => a + (v != null ? 1 : 0), 0) : 0);
    const source = count("phone_alt") >= n / 2 ? "barometer" : count("alt_m") >= n / 2 ? "GPS" : null;
    if (!source) return { source: null, list: [], alt: null, dist: null };
    const tune = source === "barometer" ? TUNING.baro : TUNING.gps;
    const raw = new Array(n);
    for (let i = 0; i < n; i++) {
      const v = source === "barometer" ? c.phone_alt[i]
        : (c.gps_acc_m?.[i] ?? 0) <= MAX_GPS_ACC_M ? c.alt_m[i] : null;
      raw[i] = v == null ? NaN : v;
    }
    const dist = new Array(n).fill(0);
    for (let i = 1; i < n; i++) {
      const dt = Math.min(Math.max(t[i] - t[i - 1], 0), 2);
      const v = speedAt(c, i) ?? speedAt(c, i - 1) ?? 0;
      dist[i] = dist[i - 1] + (v / 3.6) * dt;
    }
    const total = dist[n - 1];
    if (total < MIN_LENGTH_M) return { source, list: [], alt: raw.map((v) => (Number.isNaN(v) ? null : v)), dist };

    const gridN = Math.floor(total / STEP_M) + 1;
    const grid = new Array(gridN).fill(NaN);
    let j = 0, prev = -1;
    for (let g = 0; g < gridN; g++) {
      const d = g * STEP_M;
      while (j < n && dist[j] <= d) { if (!Number.isNaN(raw[j])) prev = j; j++; }
      let next = j;
      while (next < n && Number.isNaN(raw[next])) next++;
      if (prev >= 0 && next < n && dist[next] > dist[prev]) {
        grid[g] = raw[prev] + ((raw[next] - raw[prev]) * (d - dist[prev])) / (dist[next] - dist[prev]);
      } else if (prev >= 0) grid[g] = raw[prev];
      else if (next < n) grid[g] = raw[next];
    }
    const smooth = movingAverage(grid, Math.floor(tune.half / STEP_M));

    const list = [];
    const w = Math.floor(TRIM_WINDOW_M / STEP_M);
    for (const [a, b] of risingSegments(smooth, tune.hyst)) {
      let s = a, e = b;
      while (s + w < b && ((smooth[s + w] - smooth[s]) / TRIM_WINDOW_M) * 100 < TRIM_GRADE_PCT) s++;
      while (e - w > s && ((smooth[e] - smooth[e - w]) / TRIM_WINDOW_M) * 100 < TRIM_GRADE_PCT) e--;
      const gainM = smooth[e] - smooth[s], lengthM = (e - s) * STEP_M;
      if (gainM < MIN_GAIN_M || lengthM < MIN_LENGTH_M || (gainM / lengthM) * 100 < MIN_GRADE_PCT) continue;
      let i0 = dist.findIndex((d) => d >= s * STEP_M); if (i0 < 0) i0 = 0;
      let i1 = dist.findIndex((d) => d >= e * STEP_M); if (i1 < 0) i1 = n - 1;
      if (i1 <= i0) continue;
      list.push(climbStats(ride, i0, i1, gainM, lengthM));
    }
    // Smoothed height back on the samples (by distance): for the slope in power estimates.
    const alt = dist.map((d) => {
      const v = smooth[Math.min(gridN - 1, Math.max(0, Math.round(d / STEP_M)))];
      return Number.isNaN(v) ? null : v;
    });
    return { source, list, alt, dist };
  }

  function climbStats(ride, i0, i1, gainM, lengthM) {
    const { t, cols: c } = ride;
    const durationS = t[i1] - t[i0];
    let stoppedS = 0;
    for (let i = i0 + 1; i <= i1; i++) {
      const v = speedAt(c, i);
      if (v != null && v < STOPPED_KMH) stoppedS += Math.min(t[i] - t[i - 1], 2);
    }
    const avg = (k) => (c[k] ? RideStats.range(c[k], i0, i1)?.avg ?? null : null);
    // Where it starts and ends, to recognise the same hill in other rides.
    const fix = (i, dir) => {
      for (let j = i, steps = 0; j >= 0 && j < ride.n && steps < 40; j += dir, steps++) {
        if (c.lat?.[j] != null && c.lon?.[j] != null) return [c.lat[j], c.lon[j]];
      }
      return null;
    };
    return {
      i0, i1, gainM, lengthM, durationS, stoppedS,
      start: fix(i0, 1), end: fix(i1, -1),
      gradePct: (gainM / lengthM) * 100,
      avgKmh: durationS > 0 ? (lengthM / durationS) * 3.6 : null,
      entryKmh: speedAt(c, i0), exitKmh: speedAt(c, i1),
      fuelL: RideStats.fuelL(ride, i0, i1),
      avgRpm: avg("rpm"), avgPedal: avg("pedal"),
    };
  }

  /** Gear changes: [{i, dir}] with dir 1 = up, -1 = down. */
  function shifts(ride) {
    const g = ride.cols.gear_shift;
    const out = [];
    if (!g) return out;
    for (let i = 0; i < ride.n; i++) {
      // A shift is written over several consecutive samples; mark where it starts.
      if ((g[i] === 1 || g[i] === -1) && g[i - 1] !== g[i]) out.push({ i, dir: g[i] });
    }
    return out;
  }

  const REGEN_C = 500, REGEN_MIN_S = 30, REGEN_GAP_S = 60;

  /** DPF regenerations: [{i0, i1}] where the DPF stayed at REGEN_C or hotter (diesel only). */
  function regens(ride) {
    const temp = ride.cols.dpf_temp;
    const out = [];
    if (!temp) return out;
    const { t, n } = ride;
    let start = -1, lastHot = -1;
    const close = () => { if (start >= 0 && t[lastHot] - t[start] >= REGEN_MIN_S) out.push({ i0: start, i1: lastHot }); start = -1; };
    for (let i = 0; i < n; i++) {
      const v = temp[i];
      if (v == null) continue;
      if (v >= REGEN_C) {
        if (start < 0) start = i;
        else if (t[i] - t[lastHot] > REGEN_GAP_S) { close(); start = i; }
        lastHot = i;
      } else if (start >= 0 && t[i] - t[lastHot] > REGEN_GAP_S) close();
    }
    if (start >= 0) close();
    return out;
  }

  /** Everything at once, cached on the ride. */
  function of(ride) {
    if (!ride.findings) {
      const cl = climbs(ride);
      ride.findings = {
        climbSource: cl.source, climbs: cl.list, alt: cl.alt, dist: cl.dist,
        shifts: shifts(ride), regens: regens(ride),
      };
    }
    return ride.findings;
  }

  return { of, climbs, shifts, regens, risingSegments, movingAverage };
})();
