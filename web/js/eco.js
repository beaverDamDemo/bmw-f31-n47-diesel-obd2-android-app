/*
 * Fuel-saving view: where the fuel of a ride went, the driving habits that decide it, and the
 * same trip driven more than once. Works on the car's own fuel rate or the site's estimate.
 */
const RideEco = (() => {
  const HOLD_S = 3, MAX_DT_S = 5;
  const STAND_KMH = 3;
  const ACCEL = 0.35;            // m/s²: faster than this = speeding up / slowing down
  const NO_FUEL_LH = 0.15;       // below this the injectors are (as good as) off
  const MIN_SWING_KMH = 3;       // smaller speed changes are sensor steps and cruise control
  // High revs count only below motorway speed, where a higher gear is usually available.
  const HIGH_RPM = 2500, HIGH_RPM_MAX_KMH = 100;
  const BANDS = [50, 70, 90, 110, 130], MIN_BAND_S = 20; // steady driving, ±10 km/h
  const SAME_PLACE_M = 500, SAME_LENGTH = 0.07;

  function held(ride, key) {
    const src = ride.cols[key];
    if (!src) return null;
    let last = -1;
    return src.map((v, i) => {
      if (v != null) { last = i; return v; }
      return last >= 0 && ride.t[i] - ride.t[last] <= HOLD_S ? src[last] : null;
    });
  }

  /**
   * Speed built up again and again per distance (positive kinetic energy, m/s² × 100): every
   * speed-up costs fuel that braking throws away. About 10 = motorway, 50+ = stop and go.
   */
  function speedChanges(v, i0, i1, distM) {
    let low = null, high = null, sum = 0;
    const add = () => { if (low != null && high - low >= MIN_SWING_KMH) sum += (high ** 2 - low ** 2) / 12.96; };
    for (let i = i0; i <= i1; i++) {
      const x = v[i];
      if (x == null) continue;
      if (low == null) { low = high = x; continue; }
      if (x > high) high = x;
      else if (high - low < MIN_SWING_KMH) { if (x < low) low = high = x; }
      else if (high - x >= MIN_SWING_KMH) { add(); low = high = x; }
    }
    add();
    return distM > 500 ? (sum / distM) * 100 : null;
  }

  /** Numbers for samples i0..i1, or null when the ride has no fuel or speed values. */
  function of(ride, i0 = 0, i1 = ride.n - 1) {
    const key = RideStats.fuelKey(ride);
    const v = held(ride, ride.valueKeys.includes("speed") ? "speed" : "gps_speed_kmh");
    if (!key || !v) return null;
    const q = held(ride, key), rpm = held(ride, "rpm"), t = ride.t;
    const L = { accel: 0, steady: 0, slow: 0, stand: 0 };
    const bands = BANDS.map(() => ({ s: 0, l: 0, km: 0 }));
    let km = 0, coastKm = 0, standS = 0, highL = 0, rpmSum = 0, rpmS = 0;
    for (let i = i0; i < i1; i++) {
      const dt = t[i + 1] - t[i];
      if (v[i] == null || q[i] == null || !(dt > 0 && dt <= MAX_DT_S)) continue;
      const l = (q[i] * dt) / 3600, d = (v[i] * dt) / 3600;
      if (v[i] < STAND_KMH) { L.stand += l; standS += dt; continue; }
      km += d;
      if (q[i] < NO_FUEL_LH) coastKm += d;
      else if (rpm?.[i] != null) {
        rpmSum += rpm[i] * dt; rpmS += dt;
        if (rpm[i] > HIGH_RPM && v[i] < HIGH_RPM_MAX_KMH) highL += l;
      }
      const a0 = Math.max(i0, i - 4), a1 = Math.min(i1, i + 4), span = t[a1] - t[a0];
      const a = v[a0] != null && v[a1] != null && span > 0 && span < 10 ? (v[a1] - v[a0]) / 3.6 / span : 0;
      if (a > ACCEL) L.accel += l;
      else if (a < -ACCEL) L.slow += l;
      else {
        L.steady += l;
        const b = bands[BANDS.findIndex((c) => Math.abs(v[i] - c) < 10)];
        if (b) { b.s += dt; b.l += l; b.km += d; }
      }
    }
    const total = L.accel + L.steady + L.slow + L.stand;
    if (!(total > 0) || km < 0.5) return null;
    const cold = ride.cols.coolant?.slice(i0, i0 + 60).find((x) => x != null) ?? null;
    return {
      L, total, km, standS,
      coastPct: (coastKm / km) * 100,
      changes: speedChanges(v, i0, i1, km * 1000),
      highPct: rpmS ? (highL / total) * 100 : null,
      rpm: rpmS ? rpmSum / rpmS : null,
      standPct: (L.stand / total) * 100,
      startC: cold,
      bands: bands.map((b, k) => ({ kmh: BANDS[k], s: b.s, l: b.l, km: b.km, l100: b.s >= MIN_BAND_S ? (b.l / b.km) * 100 : null })),
    };
  }

  // ---------- several rides ----------

  /** Same car, by VIN when known. */
  const carKey = (s) => s.vin || s.car;

  function metres(a, b) {
    const rad = Math.PI / 180, x = (b[1] - a[1]) * rad * Math.cos(((a[0] + b[0]) / 2) * rad), y = (b[0] - a[0]) * rad;
    return Math.hypot(x, y) * 6371000;
  }
  function sameTrip(a, b) {
    return carKey(a) === carKey(b) && a.from && b.from && a.distKm > 1 && b.distKm > 1
      && metres(a.from, b.from) <= SAME_PLACE_M && metres(a.to, b.to) <= SAME_PLACE_M
      && Math.abs(a.distKm - b.distKm) / Math.max(a.distKm, b.distKm) <= SAME_LENGTH;
  }

  /** Logbook entries driven over the same trip at least twice: [[entries, lowest consumption first]]. */
  function trips(entries) {
    const groups = [];
    for (const e of entries.filter((x) => x.summary.eco && x.summary.l100 != null)) {
      const g = groups.find((x) => sameTrip(x[0].summary, e.summary));
      if (g) g.push(e); else groups.push([e]);
    }
    return groups.filter((g) => g.length > 1)
      .sort((a, b) => b.length - a.length)
      .map((g) => g.sort((a, b) => a.summary.l100 - b.summary.l100));
  }

  /** Average of a car's rides, for comparing one ride with it. */
  function average(summaries) {
    const list = summaries.filter((s) => s.eco && s.l100 != null);
    if (!list.length) return null;
    const mean = (f) => {
      const x = list.map((s) => [f(s), s.eco.km]).filter(([y]) => y != null);
      const w = x.reduce((a, [, k]) => a + k, 0);
      return w ? x.reduce((a, [y, k]) => a + y * k, 0) / w : null;
    };
    return {
      rides: list.length, l100: mean((s) => s.l100), coastPct: mean((s) => s.eco.coastPct), changes: mean((s) => s.eco.changes),
      highPct: mean((s) => s.eco.highPct), standPct: mean((s) => s.eco.standPct), rpm: mean((s) => s.eco.rpm),
      bands: BANDS.map((kmh, k) => {
        const l = list.reduce((a, s) => a + s.eco.bands[k].l, 0), km = list.reduce((a, s) => a + s.eco.bands[k].km, 0);
        return { kmh, l100: list.reduce((a, s) => a + s.eco.bands[k].s, 0) >= MIN_BAND_S ? (l / km) * 100 : null };
      }),
    };
  }

  const HABITS = [
    { key: "coastPct", label: "Rolling without fuel", unit: "% of distance", d: 0, better: 1, min: 3, more: "more rolling without fuel", less: "less rolling without fuel" },
    { key: "changes", label: "Speed changes", unit: "lower = smoother", d: 0, better: -1, min: 3, more: "more speeding up and braking", less: "smoother speed" },
    { key: "highPct", label: "Fuel burnt at high revs", unit: `% of fuel, over ${HIGH_RPM} rpm below ${HIGH_RPM_MAX_KMH} km/h`, d: 0, better: -1, min: 5, more: "more fuel at high revs", less: "less fuel at high revs" },
    { key: "standPct", label: "Fuel while standing", unit: "% of fuel", d: 1, better: -1, min: 1, more: "more fuel while standing", less: "less fuel while standing" },
  ];

  /** What was different in [a] compared with [b] (logbook summaries), in words. */
  function differences(a, b) {
    const out = [];
    for (const h of HABITS) {
      const x = a.eco[h.key], y = b.eco[h.key];
      if (x == null || y == null || Math.abs(x - y) < h.min) continue;
      out.push(`${x > y ? h.more : h.less} (${x.toFixed(h.d)} vs ${y.toFixed(h.d)}${h.unit.startsWith("%") ? " %" : ""})`);
    }
    const v = a.avgKmh - b.avgKmh;
    if (Math.abs(v) >= 4) out.push(`${v > 0 ? "faster" : "slower"} (${a.avgKmh.toFixed(0)} vs ${b.avgKmh.toFixed(0)} km/h average)`);
    const c = a.eco.startC != null && b.eco.startC != null ? a.eco.startC - b.eco.startC : 0;
    if (Math.abs(c) >= 20) out.push(`${c > 0 ? "warmer" : "colder"} engine at the start (${a.eco.startC.toFixed(0)} vs ${b.eco.startC.toFixed(0)} °C)`);
    if (a.regens !== b.regens) out.push(a.regens > b.regens ? "a DPF regeneration, which burns extra fuel" : "no DPF regeneration, which burns extra fuel");
    return out;
  }

  /** Up to three things to try, biggest first. General advice picked by this ride's own numbers. */
  function tips(e) {
    const out = [];
    const accel = (e.L.accel / e.total) * 100;
    if (e.standPct >= 4) out.push([e.standPct, `Standing with the engine on used ${(e.L.stand * 1000).toFixed(0)} mL. Switch it off for longer stops.`]);
    if (e.highPct >= 10) out.push([e.highPct, `${e.highPct.toFixed(0)} % of the fuel was burnt above ${HIGH_RPM} rpm while driving under ${HIGH_RPM_MAX_KMH} km/h. Shift up earlier when you don't need the power.`]);
    if (accel >= 25 && e.changes >= 20) out.push([accel - 15, `${accel.toFixed(0)} % of the fuel went into speeding up. Keep more distance, so you brake less and don't have to build the speed up again.`]);
    if (e.coastPct < 8 && e.changes >= 20) out.push([12, `Only ${e.coastPct.toFixed(0)} % of the distance was rolled without fuel. Lift off earlier before junctions and downhill, and stay in gear.`]);
    const [slow, fast] = [e.bands[2], e.bands[4].l100 != null ? e.bands[4] : e.bands[3]];
    if (slow.l100 != null && fast.l100 > slow.l100 * 1.15) out.push([10, `Steady driving around ${fast.kmh} km/h used ${fast.l100.toFixed(1)} L/100 km, around ${slow.kmh} km/h ${slow.l100.toFixed(1)}. Hills can be part of that.`]);
    return out.sort((a, b) => b[0] - a[0]).slice(0, 3).map((x) => x[1]);
  }

  // ---------- drawing ----------

  const node = (tag, text = "", className = "") => Object.assign(document.createElement(tag), { textContent: text, className });
  function table(head, rows) {
    const t = node("table", "", "lb-table eco-table");
    const h = t.createTHead().insertRow();
    head.forEach((c, j) => h.appendChild(node("th", c, j ? "num" : "")));
    const b = t.createTBody();
    for (const r of rows) {
      const tr = b.insertRow();
      r.forEach((c, j) => tr.appendChild(c instanceof Node ? c : node("td", c, j ? "num" : "")));
    }
    return t;
  }
  const num = (v, d = 0) => (v == null ? "—" : v.toFixed(d));

  /**
   * The card on the ride page.
   * @param others logbook summaries of the same car, without this ride
   * @param self this ride's own summary (whole ride), or null while a part is selected
   */
  function renderRide(card, e, est, l100, others, self) {
    card.hidden = !e;
    if (!e) return;
    const avg = average(others), box = card.querySelector("#eco-body");
    const parts = [["Speeding up", e.L.accel], ["Steady speed", e.L.steady], ["Slowing down", e.L.slow], ["Standing", e.L.stand]];
    const split = table(["Where the fuel went", est ? "mL (est.)" : "mL", "Share"], parts.map(([k, l]) => [k, num(l * 1000), `${num((l / e.total) * 100)} %`]));
    const head = avg ? ["How it was driven", "This", `Avg of ${avg.rides} other${avg.rides > 1 ? "s" : ""}`] : ["How it was driven", "This"];
    const row = (label, unit, a, b, d, better) => {
      const cell = node("td", num(a, d), "num");
      if (avg && a != null && b != null && a.toFixed(d) !== b.toFixed(d)) {
        const good = (a - b) * better > 0;
        cell.classList.add(good ? "eco-good" : "eco-bad");
        cell.append(good ? " ✓" : " ✗");
        cell.title = good ? "Better than your average" : "Worse than your average";
      }
      const name = node("td", label);
      name.append(" ", node("span", unit, "dim"));
      return avg ? [name, cell, num(b, d)] : [name, cell];
    };
    const habits = table(head, [
      row("Consumption", "L/100 km", l100, avg?.l100, 1, -1),
      ...HABITS.map((h) => row(h.label, h.unit, e[h.key], avg?.[h.key], h.d, h.better)),
      ...e.bands.map((b, k) => [b, k]).filter(([b]) => b.l100 != null)
        .map(([b, k]) => row(`Steady ${b.kmh - 10}–${b.kmh + 10} km/h`, "L/100 km", b.l100, avg?.bands[k].l100, 1, -1)),
    ]);
    box.replaceChildren(split, habits);
    const same = self ? others.filter((s) => s.eco && s.l100 != null && sameTrip(s, self)).sort((a, b) => a.l100 - b.l100) : [];
    if (same.length) box.append(node("p", verdict(self, same[0], "your best other drive of this trip")));
    const list = tips(e);
    if (list.length) {
      const ul = node("ul", "", "eco-tips");
      ul.append(...list.map((x) => node("li", x)));
      box.append(node("h3", "To try next time"), ul);
    }
    if (!avg) box.append(node("p", "Open several rides together to see this ride next to your average.", "dim"));
  }

  function verdict(a, b, name) {
    const d = a.l100 - b.l100, diff = differences(a, b);
    const start = Math.abs(d) < 0.05 ? `Same consumption as ${name}.` : `${Math.abs(d).toFixed(1)} L/100 km ${d < 0 ? "less" : "more"} than ${name}.`;
    return `${start} ${diff.length ? `What was different: ${diff.join(", ")}.` : "No clear difference in how it was driven."}`;
  }

  /** "Same trip" tables in the logbook. */
  function renderTrips(box, entries, onOpen) {
    const groups = trips(entries);
    box.hidden = !entries.some((e) => e.summary.eco);
    if (box.hidden) return;
    box.querySelector("#lb-eco-note").textContent = groups.length
      ? "Lowest consumption first ★ · traffic, wind and weather also play a part"
      : "Drive the same trip again (same start and end) and both drives are compared here";
    box.querySelector("#lb-eco-list").replaceChildren(...groups.map((g) => {
      const best = g[0].summary, latest = g.reduce((a, b) => (b.summary.start > a.summary.start ? b : a)).summary;
      const card = node("section", "", "card hill-card");
      card.append(node("h3", `${best.car} · ${best.distKm.toFixed(0)} km · ${g.length} drives`));
      const t = table(["Date", "L/100 km", "Time", "No fuel %", "Speed changes", "High revs %", "Standing %", "Start °C"], g.map((e, k) => {
        const s = e.summary, min = Math.round(s.durationS / 60);
        const date = new Date(s.start * 1000).toLocaleString([], { day: "numeric", month: "numeric", year: "2-digit", hour: "2-digit", minute: "2-digit" });
        return [`${k ? "" : "★ "}${date}`, (s.fuelEst ? "≈ " : "") + s.l100.toFixed(1), `${min} min`, num(s.eco.coastPct), num(s.eco.changes), num(s.eco.highPct), num(s.eco.standPct, 1), num(s.eco.startC)];
      }));
      [...t.tBodies[0].rows].forEach((tr, k) => {
        tr.tabIndex = 0;
        tr.title = "Open this ride";
        tr.addEventListener("click", () => onOpen(g[k]));
        tr.addEventListener("keydown", (ev) => { if (ev.key === "Enter") onOpen(g[k]); });
      });
      const wrap = node("div", "", "lb-table-wrap");
      wrap.append(t);
      card.append(wrap, node("p", latest === best ? `Your latest drive is your best. ${verdict(best, g[1].summary, "the next best")}` : `Latest drive: ${verdict(latest, best, "your best")}`));
      return card;
    }));
  }

  return { of, trips, sameTrip, average, differences, tips, carKey, renderRide, renderTrips };
})();
