/*
 * Numbers for the local AI (js/explain.js), worked out here because a language model can't be
 * trusted to calculate from thousands of rows: full-throttle pulls by RPM, how much climbs heat
 * the engine, and timing in cool vs hot intake air at the same RPM and load.
 * No GPS positions, VIN, file name or date is included.
 */
const RideFacts = (() => {
  const HOLD_S = 8;           // slow values (temperatures) stay valid this long
  const FULL_PEDAL = 85, FULL_LOAD = 90, MIN_PULL_S = 3, MIN_RPM_RISE = 500, MAX_GAP_S = 2;
  const MIN_SPREAD_C = 5, MIN_CELL = 5, MIN_WARM_C = 75;
  const TEMPS = ["iat", "cac_temp", "coolant", "oil", "egt"];
  const PULL_KEYS = ["lambda", "lambda_v", "lambda_cmd", "timing_adv", "inj_timing", "boost", "boost_target", "iat", "cac_temp", "egt", "rail_act", "rail"];

  const round = (v, d = 1) => (v == null || Number.isNaN(v) ? null : Number(v.toFixed(d)));
  const digits = (k) => (/^(lambda|boost)/.test(k) ? 2 : /^(rail|egt)/.test(k) ? 0 : 1);
  const mean = (a) => (a.length ? a.reduce((s, v) => s + v, 0) / a.length : null);

  function engine(ride) {
    const has = (k) => ride.valueKeys.includes(k);
    const label = ride.car?.label || "";
    if (/diesel/i.test(label)) return "diesel";
    if (/petrol/i.test(label)) return "petrol";
    const rail = ["rail_act", "rail"].filter(has).some((k) => (RideStats.range(ride.cols[k], 0, ride.n - 1)?.max ?? 0) > 400);
    if (rail || ["dpf_temp", "dpf_dp", "vgt_act", "vgt_cmd"].some(has)) return "diesel";
    if (["stft", "ltft", "lambda", "lambda_v", "timing_adv", "fuel_calc"].some(has)) return "petrol";
    return "unknown";
  }

  /** The column with short gaps filled from the last reading. */
  function held(ride, k) {
    const src = ride.cols[k];
    if (!src || !ride.valueKeys.includes(k)) return null;
    let last = -1;
    return src.map((v, i) => {
      if (v != null) { last = i; return v; }
      return last >= 0 && ride.t[i] - ride.t[last] <= HOLD_S ? src[last] : null;
    });
  }

  /** Runs of full throttle with rising RPM: [[i0, i1]]. */
  function pulls(ride, i0, i1) {
    const c = ride.cols, key = ["pedal", "pedal_e"].find((k) => ride.valueKeys.includes(k));
    const src = key ? c[key] : c.load, min = key ? FULL_PEDAL : FULL_LOAD;
    if (!src || !c.rpm) return [];
    const out = [];
    let a = -1, b = -1;
    const close = () => {
      if (a >= 0 && ride.t[b] - ride.t[a] >= MIN_PULL_S) {
        const r = RideStats.range(c.rpm, a, b);
        if (r && r.max - r.min >= MIN_RPM_RISE) out.push([a, b]);
      }
      a = -1;
    };
    for (let i = i0; i <= i1; i++) {
      if (a >= 0 && ride.t[i] - ride.t[b] > MAX_GAP_S) close();
      if (src[i] == null) continue;
      if (src[i] >= min) { if (a < 0) a = i; b = i; } else close();
    }
    close();
    return out;
  }

  function pullFacts(ride, i0, i1, H) {
    const list = pulls(ride, i0, i1);
    if (!list.length) return { found: 0, note: "No full-throttle acceleration of 3 s or more with rising RPM." };
    const keys = PULL_KEYS.filter((k) => H(k));
    const bins = new Map();
    for (const [a, b] of list) {
      for (let i = a; i <= b; i++) {
        const rpm = ride.cols.rpm[i];
        if (rpm == null || ride.cols.gear_shift?.[i]) continue; // a gear change isn't full power
        const g = Math.round(rpm / 500) * 500;
        if (!bins.has(g)) bins.set(g, []);
        bins.get(g).push(i);
      }
    }
    const byRpm = [...bins].filter(([, ix]) => ix.length >= 2).sort((x, y) => x[0] - y[0]).map(([rpm, ix]) => {
      const row = { rpm_about: rpm, samples: ix.length };
      for (const k of keys) {
        const v = round(mean(ix.map((i) => H(k)[i]).filter((x) => x != null)), digits(k));
        if (v != null) row[k] = v;
      }
      return row;
    });
    return { found: list.length, total_seconds: round(list.reduce((s, [a, b]) => s + ride.t[b] - ride.t[a], 0)), average_by_rpm: byRpm };
  }

  /** Mean over the first/last seconds of a stretch, so one odd reading doesn't decide. */
  function edge(ride, col, from, to, dir) {
    const vals = [];
    for (let i = dir > 0 ? from : to; i >= from && i <= to; i += dir) {
      if (Math.abs(ride.t[i] - ride.t[dir > 0 ? from : to]) > 10) break;
      if (col[i] != null) vals.push(col[i]);
    }
    return mean(vals);
  }

  function climbFacts(ride, i0, i1, H) {
    const inside = RideFindings.of(ride).climbs.filter((c) => c.i0 <= i1 && c.i1 >= i0);
    return inside.sort((a, b) => b.gainM - a.gainM).slice(0, 4).map((c) => {
      const row = {
        height_gain_m: Math.round(c.gainM), length_km: round(c.lengthM / 1000), grade_pct: round(c.gradePct),
        duration_s: Math.round(c.durationS), avg_kmh: round(c.avgKmh, 0), avg_rpm: round(c.avgRpm, 0),
      };
      if (H("load")) row.avg_load_pct = round(RideStats.range(H("load"), c.i0, c.i1)?.avg, 0);
      for (const k of TEMPS) {
        if (!H(k)) continue;
        const bottom = edge(ride, H(k), c.i0, c.i1, 1), top = edge(ride, H(k), c.i0, c.i1, -1);
        if (bottom == null || top == null) continue;
        row[`${k}_c`] = { bottom: round(bottom), top: round(top), change: round(top - bottom), hottest: round(RideStats.range(H(k), c.i0, c.i1).max) };
      }
      return row;
    });
  }

  /** Timing in cool vs hot intake air, compared only within the same RPM and load. */
  function heatTiming(ride, i0, i1, H, eng) {
    const key = eng === "diesel" ? "inj_timing" : "timing_adv", tempKey = H("cac_temp") ? "cac_temp" : "iat";
    const what = key === "inj_timing" ? "injection timing" : "ignition timing advance";
    const timing = H(key), temp = H(tempKey), load = H("load"), rpm = H("rpm"), cool = H("coolant");
    if (!timing || !temp || !load || !rpm) return { result: `cannot tell: ${what}, intake temperature, load or RPM was not recorded` };
    const ix = [];
    for (let i = i0; i <= i1; i++) {
      if (timing[i] == null || temp[i] == null || !(load[i] >= 60) || !(rpm[i] >= 1500)) continue;
      if (ride.cols.gear_shift?.[i] || (cool && !(cool[i] >= MIN_WARM_C))) continue; // cold engines use other timing
      ix.push(i);
    }
    const sorted = ix.map((i) => temp[i]).sort((a, b) => a - b);
    const lo = sorted[Math.floor(sorted.length * 0.3)], hi = sorted[Math.floor(sorted.length * 0.7)];
    if (sorted.length < 20 || hi - lo < MIN_SPREAD_C) {
      return { result: "cannot tell: too little high-load driving with a warm engine, or the intake temperature hardly changed" };
    }
    const cells = new Map();
    for (const i of ix) {
      const id = `${Math.floor(rpm[i] / 500) * 500}|${Math.floor(Math.min(load[i], 99.9) / 10) * 10}`;
      if (!cells.has(id)) cells.set(id, { cold: [], hot: [] });
      if (temp[i] <= lo) cells.get(id).cold.push(i); else if (temp[i] >= hi) cells.get(id).hot.push(i);
    }
    const avg = (list, col) => mean(list.map((i) => col[i]));
    const rows = [];
    let sum = 0, weight = 0;
    for (const [id, { cold, hot }] of cells) {
      if (cold.length < MIN_CELL || hot.length < MIN_CELL) continue;
      const [r, l] = id.split("|").map(Number);
      const a = avg(cold, timing), b = avg(hot, timing), w = Math.min(cold.length, hot.length);
      sum += (b - a) * w; weight += w;
      rows.push({
        rpm: `${r}-${r + 500}`, load_pct: `${l}-${l + 10}`,
        cool_air: { temp_c: round(avg(cold, temp)), timing_deg: round(a), samples: cold.length },
        hot_air: { temp_c: round(avg(hot, temp)), timing_deg: round(b), samples: hot.length },
        timing_change_deg: round(b - a), w,
      });
    }
    if (!rows.length) return { result: "cannot tell: cool and hot air never occurred at the same RPM and load" };
    const d = sum / weight;
    const verdict = Math.abs(d) < 1 ? "no clear change (under 1 degree)"
      : `${Math.abs(d).toFixed(1)} degrees ${d < 0 ? "LESS advance (later)" : "MORE advance (earlier)"} in hot air`;
    return {
      compared: `${what}, same RPM and load band, warm engine, temperature from ${tempKey}`, result: verdict,
      comparisons: rows.sort((x, y) => y.w - x.w).slice(0, 6).map(({ w, ...r }) => r),
    };
  }

  const EXPECTED = {
    petrol: ["lambda", "lambda_cmd", "timing_adv", "boost", "iat", "cac_temp", "ambient", "oil", "egt", "stft", "ltft"],
    diesel: ["inj_timing", "boost", "boost_target", "rail_act", "iat", "cac_temp", "ambient", "oil", "egt", "dpf_temp"],
  };

  /** Everything the AI gets about samples i0..i1. */
  function of(ride, i0, i1) {
    const cache = {};
    const H = (k) => (k in cache ? cache[k] : (cache[k] = held(ride, k)));
    const eng = engine(ride);
    const s = RideStats.summary(ride, i0, i1);
    const ranges = {};
    for (const k of ["load", "boost", "iat", "cac_temp", "ambient", "coolant", "oil", "egt", "dpf_temp", "stft", "ltft", "lambda", "timing_adv", "inj_timing", "voltage"]) {
      const r = H(k) && RideStats.range(H(k), i0, i1);
      if (r) ranges[k] = { min: round(r.min, digits(k)), avg: round(r.avg, digits(k)), max: round(r.max, digits(k)) };
    }
    const names = {};
    const used = new Set([...Object.keys(ranges), ...PULL_KEYS.filter((k) => H(k))]);
    for (const k of used) names[k] = `${ride.docs[k]?.name || k}${ride.docs[k]?.unit ? ` [${ride.docs[k].unit}]` : ""}`;
    const missing = (EXPECTED[eng] || EXPECTED.petrol).filter((k) => !ride.valueKeys.includes(k)
      && !(k === "lambda" && ride.valueKeys.includes("lambda_v")) && !(k === "rail_act" && ride.valueKeys.includes("rail")));
    const regens = RideFindings.of(ride).regens.filter((r) => r.i0 <= i1 && r.i1 >= i0).length;
    return {
      engine: eng,
      ...(ride.car?.label ? { car: ride.car.label } : {}),
      ...(/synthetic/i.test(ride.title) ? { note: "synthetic demo data, not a real drive" } : {}),
      part: i0 === 0 && i1 === ride.n - 1 ? "whole ride" : "selected part of the ride",
      summary: {
        duration_min: round(s.durationS / 60), distance_km: round(s.distKm), avg_kmh: round(s.avgKmh, 0), max_kmh: round(s.maxKmh, 0),
        fuel_l: round(s.fuelL, 2), l_per_100km: round(s.l100), ...(s.fuelEst ? { fuel_note: "fuel is estimated from intake pressure and engine size, not measured" } : {}), max_rpm: round(s.maxRpm, 0),
      },
      value_names: names,
      ranges,
      full_throttle: pullFacts(ride, i0, i1, H),
      climbs: climbFacts(ride, i0, i1, H),
      timing_vs_heat: heatTiming(ride, i0, i1, H, eng),
      ...(eng === "diesel" ? { dpf_regenerations: regens } : {}),
      not_recorded: [...missing, "knock sensor"],
    };
  }

  return { of, engine, pulls };
})();
