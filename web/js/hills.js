/*
 * Hill climbs: one climb in detail (power, climb rate, power band, turbo, heat), and attempts of
 * the same hill side by side. Power is estimated from physics, not read from the car:
 *   P = m·g·v·grade + m·a·v + ½·ρ·CdA·v³ + Crr·m·g·v
 * with the same constants as the app's EfficiencyMap.kt.
 */
const RideHills = (() => {
  const G = 9.81, AIR_DENSITY = 1.2, CDA_M2 = 0.65, ROLLING = 0.012;
  const GRADE_SPAN_M = 40, ACCEL_SPAN = 4; // samples either side (2 per second)
  const DEFAULT_MASS_KG = 1250;
  const SAME_HILL_M = 200;
  const BANDS = { diesel: [1750, 3500], petrol: [3000, 6000] };
  const COLORS = ["#338ced", "#e76624", "#2fb37a", "#b06ad9", "#d9b200", "#e0567a", "#3fc1c9", "#9aa5b1"];
  const AXIS = "#8b96a3", GRID = "#232c36", HEIGHT = 150;
  const fmt = RideCharts.fmt;
  const mmss = (s) => { s = Math.round(s); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };

  // ---------- weight ----------

  const massKey = (ride) => `dieselscope.mass.${ride.car?.vin || ride.car?.label || "unknown"}`;

  /** {kg, source}: your setting on this website, else the app's (CSV), else the default. */
  function massOf(ride) {
    const own = Number(localStorage.getItem(massKey(ride)));
    if (own > 0) return { kg: own, source: "yours" };
    if (ride.carMass && !ride.carMass.isDefault) return { kg: ride.carMass.kg, source: "app" };
    return { kg: ride.carMass?.kg || DEFAULT_MASS_KG, source: "default" };
  }
  function setMass(ride, kg) {
    if (kg > 0) localStorage.setItem(massKey(ride), String(Math.round(kg)));
    else localStorage.removeItem(massKey(ride));
  }

  // ---------- one climb ----------

  function haversineM(a, b) {
    const R = 6371000, rad = Math.PI / 180;
    const dLat = (b[0] - a[0]) * rad, dLon = (b[1] - a[1]) * rad;
    const h = Math.sin(dLat / 2) ** 2 + Math.cos(a[0] * rad) * Math.cos(b[0] * rad) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.asin(Math.sqrt(h));
  }

  function fuelType(ride) {
    return /petrol/i.test(ride.car?.label || "") ? "petrol" : "diesel";
  }

  /** Speed in km/h at every sample: the car's, else GPS, else the last one (≤ 8 s old). */
  function speeds(ride) {
    const c = ride.cols, out = new Array(ride.n).fill(null);
    let last = null, lastT = -Infinity;
    for (let i = 0; i < ride.n; i++) {
      const v = c.speed?.[i] ?? c.gps_speed_kmh?.[i] ?? null;
      if (v != null) { last = v; lastT = ride.t[i]; }
      out[i] = v ?? (ride.t[i] - lastT <= 8 ? last : null);
    }
    return out;
  }

  /** Last value at or before i (≤ 8 s old), for values read every few seconds. */
  function held(arr, t, i) {
    if (!arr) return null;
    for (let j = i; j >= 0 && t[i] - t[j] <= 8; j--) if (arr[j] != null) return arr[j];
    return null;
  }

  /**
   * Everything about samples i0..i1 of a ride. Arrays are per sample of the climb, x = metres
   * from its start.
   */
  function analyse(ride, i0, i1, massKg) {
    const f = RideFindings.of(ride);
    const { t, cols: c } = ride;
    const kmh = speeds(ride);
    const dist = f.dist || ride.trackM;
    const alt = f.alt;
    const n = i1 - i0 + 1;
    const x = [], altOut = [], speed = [], rpm = [], pedal = [], boost = [], target = [], grade = [], power = [];
    // Grade from the smoothed height over ±20 m of road.
    let lo = 0, hi = i0;
    for (let i = i0; i <= i1; i++) {
      x.push(dist[i] - dist[i0]);
      altOut.push(alt?.[i] ?? null);
      speed.push(kmh[i]);
      rpm.push(held(c.rpm, t, i));
      pedal.push(held(c.pedal, t, i));
      boost.push(held(c.boost, t, i));
      target.push(held(c.boost_target, t, i));
      while (lo < i && dist[i] - dist[lo + 1] >= GRADE_SPAN_M / 2) lo++;
      while (hi < ride.n - 1 && dist[hi] - dist[i] < GRADE_SPAN_M / 2) hi++;
      const span = dist[hi] - dist[lo];
      const g = alt && span >= GRADE_SPAN_M / 2 && alt[hi] != null && alt[lo] != null ? (alt[hi] - alt[lo]) / span : grade.length ? grade[grade.length - 1] : 0;
      grade.push(g);
    }
    for (let k = 0; k < n; k++) {
      const i = i0 + k;
      const v = kmh[i] == null ? null : kmh[i] / 3.6;
      if (v == null) { power.push(null); continue; }
      const a0 = Math.max(0, i - ACCEL_SPAN), a1 = Math.min(ride.n - 1, i + ACCEL_SPAN);
      const va = kmh[a0], vb = kmh[a1], dt = t[a1] - t[a0];
      const acc = va != null && vb != null && dt > 0 ? (vb - va) / 3.6 / dt : 0;
      const w = massKg * G * v * grade[k] + massKg * acc * v + 0.5 * AIR_DENSITY * CDA_M2 * v ** 3 + ROLLING * massKg * G * v;
      power.push(w / 1000);
    }
    const kw = smooth(power, 3);

    // Numbers
    const durationS = t[i1] - t[i0];
    const lengthM = x[n - 1];
    const gainM = alt && alt[i1] != null && alt[i0] != null ? alt[i1] - alt[i0] : null;
    const pos = kw.filter((p) => p != null);
    const avgKw = pos.length ? pos.reduce((a, p) => a + Math.max(0, p), 0) / pos.length : null;
    let peakKw = null;
    for (let k = 0; k < n; k++) { // best 5 s average (10 samples)
      let s = 0, cnt = 0;
      for (let j = k; j < n && t[i0 + j] - t[i0 + k] < 5; j++) if (kw[j] != null) { s += kw[j]; cnt++; }
      if (cnt >= 5 && (peakKw == null || s / cnt > peakKw)) peakKw = s / cnt;
    }
    const maxGrade = grade.length ? Math.max(...smooth(grade, 10).map((g) => g ?? -1)) * 100 : null;

    // Power band: time on the climb on the throttle (pedal ≥ 15 %, not coasting), by RPM.
    const type = fuelType(ride), band = BANDS[type];
    let below = 0, inBand = 0, above = 0, lug = 0;
    for (let k = 1; k < n; k++) {
      const dt = Math.min(t[i0 + k] - t[i0 + k - 1], 2);
      if (rpm[k] == null || (pedal[k] != null && pedal[k] < 15)) continue;
      if (rpm[k] < band[0]) { below += dt; if (pedal[k] == null || pedal[k] >= 60) lug += dt; } else if (rpm[k] <= band[1]) inBand += dt; else above += dt;
    }
    const pressed = below + inBand + above;

    // Turbo: boost short of target with the pedal down; time to reach it after flooring it.
    let deficit = null, lagS = null;
    if (c.boost_target) {
      let s = 0, cnt = 0;
      const lags = [];
      let since = null;
      for (let k = 0; k < n; k++) {
        if (pedal[k] != null && pedal[k] >= 80 && boost[k] != null && target[k] != null) { s += target[k] - boost[k]; cnt++; }
        const floored = pedal[k] != null && pedal[k] >= 80;
        if (floored && since == null && (k === 0 || (pedal[k - 1] ?? 0) < 80)) since = t[i0 + k];
        if (!floored) since = null;
        if (since != null && boost[k] != null && target[k] != null && boost[k] >= target[k] - 0.1) { lags.push(t[i0 + k] - since); since = null; }
      }
      if (cnt) deficit = s / cnt;
      if (lags.length) lagS = lags.sort((a, b) => a - b)[Math.floor(lags.length / 2)];
    }

    // Heat: at the bottom, at the top, hottest on the way.
    const heat = [["egt", "Exhaust gas"], ["coolant", "Coolant"], ["oil", "Oil"], ["iat", "Intake air"]]
      .filter(([k]) => ride.valueKeys.includes(k))
      .map(([k, label]) => {
        const r = RideStats.range(c[k], i0, i1);
        return { label, start: held(c[k], t, i0 + Math.min(n - 1, 10)), top: held(c[k], t, i1), max: r?.max ?? null };
      })
      .filter((h) => h.max != null);

    const shiftsIn = f.shifts.filter((s) => s.i >= i0 && s.i <= i1).length;
    const fuelL = RideStats.fuelL(ride, i0, i1);
    return {
      ride, i0, i1, massKg, type, band,
      series: { x, alt: altOut, speed, rpm, pedal, boost, target, kw },
      durationS, lengthM, gainM,
      climbRate: gainM != null && durationS > 0 ? gainM / (durationS / 60) : null,
      avgKmh: durationS > 0 ? (lengthM / durationS) * 3.6 : null,
      entryKmh: kmh[i0], exitKmh: kmh[i1],
      gradePct: gainM != null && lengthM > 0 ? (gainM / lengthM) * 100 : null, maxGradePct: maxGrade,
      peakKw, avgKw, fuelL, fuelEst: RideStats.fuelKey(ride) === RideFuel.KEY, l100: fuelL != null && lengthM > 0 ? fuelL / (lengthM / 100000) : null,
      shifts: shiftsIn,
      bandShare: pressed > 0 ? { below: below / pressed, in: inBand / pressed, above: above / pressed, lug: lug / pressed } : null,
      deficit, lagS, heat,
    };
  }

  function smooth(arr, half) {
    return arr.map((_, i) => {
      let s = 0, cnt = 0;
      for (let j = Math.max(0, i - half); j <= Math.min(arr.length - 1, i + half); j++) if (arr[j] != null) { s += arr[j]; cnt++; }
      return arr[i] == null ? null : s / cnt;
    });
  }

  // ---------- the same hill ----------

  /** Climbs of logbook entries grouped by hill: start and end each within SAME_HILL_M. */
  function group(entries) {
    const groups = [];
    for (const entry of entries) {
      for (const [k, c] of (entry.summary.hills || []).entries()) {
        if (!c.start || !c.end) continue;
        const g = groups.find((g) => haversineM(g.ref.start, c.start) <= SAME_HILL_M && haversineM(g.ref.end, c.end) <= SAME_HILL_M);
        const attempt = { entry, k, climb: c };
        if (g) g.attempts.push(attempt); else groups.push({ ref: c, attempts: [attempt] });
      }
    }
    for (const g of groups) {
      g.attempts.sort((a, b) => (b.climb.climbRate ?? 0) - (a.climb.climbRate ?? 0));
    }
    return groups.sort((a, b) => b.attempts.length - a.attempts.length || b.ref.gainM - a.ref.gainM);
  }

  /**
   * The stretch [i0, i1] of a ride nearest to the reference hill's start and end points, so every
   * attempt is timed over the same road. Falls back to the ride's own climb.
   */
  function stretch(ride, climb, ref) {
    const c = ride.cols;
    const near = (around, point) => {
      let best = -1, bestD = Infinity;
      for (let i = Math.max(0, around - 120); i <= Math.min(ride.n - 1, around + 120); i++) {
        if (c.lat?.[i] == null || c.lon?.[i] == null) continue;
        const d = haversineM(point, [c.lat[i], c.lon[i]]);
        if (d < bestD) { bestD = d; best = i; }
      }
      return bestD <= SAME_HILL_M ? best : -1;
    };
    if (!ref || ref === climb || !ref.start || !ref.end) return [climb.i0, climb.i1];
    const s = near(climb.i0, ref.start), e = near(climb.i1, ref.end);
    return s >= 0 && e > s ? [s, e] : [climb.i0, climb.i1];
  }

  // ---------- view ----------

  class View {
    /** @param el #hills  @param handlers { onBack() } */
    constructor(el, handlers) {
      this.el = el;
      this.handlers = handlers;
      this.charts = [];
      this.map = null;
      this.ro = new ResizeObserver(() => this.resize());
      this.ro.observe(el.querySelector("#hl-charts"));
      el.querySelector("#hl-back").addEventListener("click", () => handlers.onBack());
      const mass = el.querySelector("#hl-mass");
      mass.addEventListener("change", () => {
        const kg = Number(mass.value);
        setMass(this.attempts[this.focus].ride, kg >= 500 && kg <= 5000 ? kg : 0);
        this.render();
      });
      el.querySelector("#hl-mass-reset").addEventListener("click", () => { setMass(this.attempts[this.focus].ride, 0); this.render(); });
    }

    /** attempts: [{ride, i0, i1}] of the same hill; focus = the one shown in detail. */
    show(attempts, focus = 0) {
      this.attempts = attempts;
      this.focus = focus;
      this.render();
    }

    render() {
      this.results = this.attempts.map((a) => analyse(a.ride, a.i0, a.i1, massOf(a.ride).kg));
      const r = this.results[this.focus];
      const ride = r.ride;
      const when = new Date(ride.t[r.i0] * 1000).toLocaleString([], { weekday: "short", day: "numeric", month: "numeric", year: "numeric", hour: "2-digit", minute: "2-digit" });
      this.el.querySelector("#hl-sub").textContent = [
        r.gainM != null ? `+${Math.round(r.gainM)} m over ${(r.lengthM / 1000).toFixed(2)} km` : `${(r.lengthM / 1000).toFixed(2)} km`,
        r.gradePct != null ? `${r.gradePct.toFixed(1)} %` : null,
        ride.car?.label, when,
      ].filter(Boolean).join(" · ");
      const m = massOf(ride);
      const mass = this.el.querySelector("#hl-mass");
      mass.value = m.kg;
      this.el.querySelector("#hl-mass-note").textContent =
        m.source === "yours" ? "your setting" : m.source === "app" ? "from the app" : "default – enter yours";
      this.el.querySelector("#hl-mass-reset").hidden = m.source !== "yours";
      this.renderStats(r);
      this.renderBand(r);
      this.renderHeat(r);
      this.renderAttempts();
      this.renderMap();
      this.renderCharts();
    }

    renderStats(r) {
      const tiles = [
        ["Time", mmss(r.durationS), "min:s"],
        ["Climb rate", r.climbRate, "m/min"],
        ["Avg speed", r.avgKmh, "km/h"],
        ["In → out", r.entryKmh != null && r.exitKmh != null ? `${Math.round(r.entryKmh)} → ${Math.round(r.exitKmh)}` : null, "km/h"],
        ["Peak power", r.peakKw, "kW", "Best 5 s, estimated at the wheels"],
        ["Avg power", r.avgKw, "kW", "Estimated at the wheels"],
        ["Steepest", r.maxGradePct, "%"],
        [`Fuel${r.fuelEst ? " (est.)" : ""}`, r.fuelL != null ? r.fuelL * 1000 : null, "mL"],
        [`Consumption${r.fuelEst ? " (est.)" : ""}`, r.l100, "L/100 km"],
        ["Gear changes", r.shifts || null, ""],
        ["Turbo lag", r.lagS, "s", "Typical time from flooring it to reaching the boost asked for"],
        ["Boost short", r.deficit, "bar", "Average boost below target with the pedal ≥ 80 %"],
      ];
      const box = this.el.querySelector("#hl-stats");
      box.replaceChildren(...tiles.filter(([, v]) => v != null).map(([label, v, u, tip]) => {
        const d = document.createElement("div");
        d.className = "card stat";
        if (tip) d.title = tip;
        const val = Object.assign(document.createElement("div"), { className: "value", textContent: typeof v === "number" ? fmt(v) : v });
        if (u) val.appendChild(Object.assign(document.createElement("small"), { textContent: u }));
        d.append(Object.assign(document.createElement("div"), { className: "label", textContent: label }), val);
        return d;
      }));
    }

    renderBand(r) {
      const card = this.el.querySelector("#hl-band-card");
      card.hidden = !r.bandShare;
      if (!r.bandShare) return;
      const s = r.bandShare, pct = (v) => `${Math.round(v * 100)} %`;
      this.el.querySelector("#hl-band-title").textContent = `${r.band[0]}–${r.band[1]} rpm (${r.type})`;
      const bar = this.el.querySelector("#hl-band-bar");
      bar.replaceChildren(...[["below", s.below], ["in", s.in], ["above", s.above]].filter(([, v]) => v > 0).map(([k, v]) => {
        const i = document.createElement("i");
        i.className = `band-${k}`;
        i.style.flexGrow = v;
        i.title = `${k === "in" ? "In the power band" : k === "below" ? "Below the band" : "Above the band"}: ${pct(v)}`;
        if (v >= 0.08) i.textContent = pct(v);
        return i;
      }));
      const words = [`${pct(s.in)} of the time on the pedal in the power band`];
      if (s.lug >= 0.1) words.push(`${pct(s.lug)} lugging (low RPM, pedal ≥ 60 %) – a lower gear pulls harder and is easier on the engine`);
      else if (s.below >= 0.25) words.push(`${pct(s.below)} below it – a lower gear would pull harder`);
      if (s.above >= 0.2) words.push(`${pct(s.above)} above it – shift up a little earlier`);
      this.el.querySelector("#hl-band-text").textContent = words.join(" · ");
    }

    renderHeat(r) {
      const card = this.el.querySelector("#hl-heat-card");
      card.hidden = !r.heat.length;
      const tb = this.el.querySelector("#hl-heat tbody");
      tb.replaceChildren(...r.heat.map((h) => {
        const tr = document.createElement("tr");
        tr.innerHTML = "<th></th><td class='num'></td><td class='num'></td><td class='num'></td>";
        const v = (x) => (x == null ? "—" : `${Math.round(x)} °C`);
        [h.label, v(h.start), v(h.top), v(h.max)].forEach((s, k) => { tr.children[k].textContent = s; });
        return tr;
      }));
    }

    renderAttempts() {
      const card = this.el.querySelector("#hl-attempts-card");
      card.hidden = this.results.length < 2;
      if (card.hidden) return;
      const best = this.results.reduce((b, r, k) => (r.durationS < this.results[b].durationS ? k : b), 0);
      const tb = this.el.querySelector("#hl-attempts tbody");
      tb.replaceChildren(...this.results.map((r, k) => {
        const tr = document.createElement("tr");
        tr.className = k === this.focus ? "focus" : "";
        tr.tabIndex = 0;
        tr.title = "Show this attempt in detail";
        const date = new Date(r.ride.t[r.i0] * 1000).toLocaleString([], { day: "numeric", month: "numeric", year: "2-digit", hour: "2-digit", minute: "2-digit" });
        const cells = [
          date, mmss(r.durationS) + (k === best ? " ★" : ""), r.climbRate != null ? fmt(r.climbRate) : "—",
          r.avgKmh != null ? Math.round(r.avgKmh) : "—",
          r.entryKmh != null ? Math.round(r.entryKmh) : "—",
          r.peakKw != null ? Math.round(r.peakKw) : "—",
          r.fuelL != null ? (r.fuelEst ? "≈ " : "") + Math.round(r.fuelL * 1000) : "—",
        ];
        const sw = document.createElement("td");
        sw.innerHTML = `<i class="swatch" style="background:${COLORS[k % COLORS.length]}"></i>`;
        tr.appendChild(sw);
        cells.forEach((c, j) => tr.appendChild(Object.assign(document.createElement("td"), { textContent: String(c), className: j ? "num" : "" })));
        const pick = () => { this.focus = k; this.render(); };
        tr.addEventListener("click", pick);
        tr.addEventListener("keydown", (e) => { if (e.key === "Enter") pick(); });
        return tr;
      }));
    }

    renderMap() {
      const box = this.el.querySelector("#hl-map");
      const anyGps = this.results.some((r) => r.ride.gps.length);
      box.parentElement.hidden = !anyGps;
      if (!anyGps) return;
      if (!this.map) {
        this.map = L.map(box, { preferCanvas: true });
        L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
          maxZoom: 19, className: "tiles-dark",
          attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
        }).addTo(this.map);
        this.layer = L.layerGroup().addTo(this.map);
        this.marker = L.circleMarker([0, 0], { radius: 7, color: "#0b0e12", weight: 2, fillColor: "#fff", fillOpacity: 1, interactive: false });
      }
      this.layer.clearLayers();
      const bounds = L.latLngBounds([]);
      const order = this.results.map((_, k) => k).filter((k) => k !== this.focus).concat(this.focus);
      for (const k of order) {
        const r = this.results[k], c = r.ride.cols;
        const pts = [];
        for (let i = r.i0; i <= r.i1; i++) if (c.lat[i] != null && c.lon[i] != null) pts.push([c.lat[i], c.lon[i]]);
        if (!pts.length) continue;
        pts.forEach((p) => bounds.extend(p));
        const color = this.results.length > 1 ? COLORS[k % COLORS.length] : "#ffb300";
        L.polyline(pts, { color: "#05070a", weight: 8, opacity: 0.8 }).addTo(this.layer);
        L.polyline(pts, { color, weight: k === this.focus ? 5 : 3 }).addTo(this.layer);
        if (k === this.focus) {
          L.circleMarker(pts[0], { radius: 5, color, fillColor: "#0b0e12", fillOpacity: 1, weight: 2 }).bindTooltip("Bottom").addTo(this.layer);
          L.circleMarker(pts[pts.length - 1], { radius: 5, color, fillColor: color, fillOpacity: 1, weight: 2 }).bindTooltip("Top").addTo(this.layer);
        }
      }
      this.map.invalidateSize();
      if (bounds.isValid()) this.map.fitBounds(bounds, { padding: [24, 24] });
    }

    /** Charts over distance from the bottom; every attempt when there are several. */
    renderCharts() {
      this.charts.forEach((u) => u.destroy());
      this.charts = [];
      const box = this.el.querySelector("#hl-charts");
      box.replaceChildren();
      const width = box.clientWidth;
      const multi = this.results.length > 1;
      const focus = this.results[this.focus];
      // Common x grid every 10 m, so attempts line up.
      const end = Math.max(...this.results.map((r) => r.series.x[r.series.x.length - 1]));
      const grid = [];
      for (let d = 0; d <= end; d += 10) grid.push(d);
      const at = this.results.map((r) => {
        const out = [];
        let j = 0;
        for (const d of grid) {
          while (j < r.series.x.length - 1 && r.series.x[j] < d) j++;
          out.push(d > r.series.x[r.series.x.length - 1] ? -1 : j);
        }
        return out;
      });
      this.at = at;
      const xs = grid.map((d) => d / 1000);
      const pick = (k, key) => at[k].map((j) => (j < 0 ? null : this.results[k].series[key][j]));
      const style = (k) => ({
        stroke: multi ? COLORS[k % COLORS.length] : COLORS[0],
        width: !multi || k === this.focus ? 2 : 1.25,
        alpha: !multi || k === this.focus ? 1 : 0.75,
      });

      const panels = [
        { title: "Height", unit: "m", key: "alt", fill: true },
        { title: "Speed", unit: "km/h", key: "speed" },
        { title: "Power (estimated)", unit: "kW", key: "kw", note: `at the wheels · ${Math.round(focus.massKg)} kg` },
        { title: "RPM", unit: "rpm", key: "rpm", band: focus.band },
        { title: "Pedal", unit: "%", key: "pedal" },
      ];
      for (const p of panels) {
        const shown = this.results.map((_, k) => k).filter((k) => this.results[k].series[p.key].some((v) => v != null));
        if (!shown.length) continue;
        const series = shown.map((k) => ({
          label: multi ? `#${k + 1}` : p.title, ...style(k), points: { show: false }, spanGaps: true,
          fill: p.fill && k === this.focus ? "#338ced22" : undefined,
          value: (u, v) => (v == null ? "—" : `${fmt(v)} ${p.unit}`),
        }));
        this.chart(box, p, xs, shown.map((k) => pick(k, p.key)), series, width);
      }
      // Turbo: the attempt in detail only (boost vs what the engine asked for).
      if (focus.series.boost.some((v) => v != null)) {
        const data = [pick(this.focus, "boost")];
        const series = [{ label: "Boost", stroke: COLORS[0], width: 2, points: { show: false }, spanGaps: true, value: (u, v) => (v == null ? "—" : `${fmt(v)} bar`) }];
        if (focus.series.target.some((v) => v != null)) {
          data.push(pick(this.focus, "target"));
          series.push({ label: "Target", stroke: "#d9b200", width: 1.5, dash: [5, 4], points: { show: false }, spanGaps: true, value: (u, v) => (v == null ? "—" : `${fmt(v)} bar`) });
        }
        this.chart(box, { title: "Boost vs target", unit: "bar", note: multi ? `attempt #${this.focus + 1}` : "" }, xs, data, series, width);
      }
      this.scatter(box, focus, width);
    }

    chart(box, p, xs, data, series, width) {
      const sec = box.appendChild(document.createElement("section"));
      sec.className = "chart";
      sec.innerHTML = `<h3>${p.title} <span class="unit">${p.unit}${p.note ? " · " + p.note : ""}</span></h3>`;
      const band = p.band;
      const u = new uPlot({
        width, height: HEIGHT,
        scales: { x: { time: false } },
        cursor: { sync: { key: "hill" }, drag: { x: true, y: false }, points: { size: 8, width: 2, stroke: "#11161c" } },
        legend: { live: true },
        axes: [
          { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { stroke: GRID, width: 1 }, values: (u, vals) => vals.map((v) => `${fmt(v)} km`) },
          { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { show: false }, size: 52, values: (u, vals) => vals.map((v) => (v == null ? "" : fmt(v))) },
        ],
        series: [{ value: (u, v) => (v == null ? "—" : `${fmt(v)} km`) }, ...series],
        hooks: {
          setCursor: [(u) => this.cursor(u.cursor.idx)],
          setScale: [(u, key) => { if (key === "x") this.zoomed(u); }],
          drawClear: band ? [(u) => {
            // The power band as a faint stripe behind the RPM lines.
            const ctx = u.ctx, { top, height } = u.bbox;
            const y0 = Math.max(top, u.valToPos(band[1], "y", true)), y1 = Math.min(top + height, u.valToPos(band[0], "y", true));
            if (y1 <= y0) return;
            ctx.save();
            ctx.fillStyle = "rgba(47, 179, 122, 0.10)";
            ctx.fillRect(u.bbox.left, y0, u.bbox.width, y1 - y0);
            ctx.restore();
          }] : [],
        },
      }, [xs, ...data], sec);
      this.charts.push(u);
    }

    /** Power against RPM on the throttle: where the engine pulls best on this hill. */
    scatter(box, r, width) {
      const s = r.series, pts = [];
      for (let k = 0; k < s.x.length; k++) {
        if (s.rpm[k] == null || s.kw[k] == null || s.kw[k] <= 0) continue;
        if (s.pedal[k] != null && s.pedal[k] < 15) continue;
        pts.push([s.rpm[k], s.kw[k]]);
      }
      if (pts.length < 10) return;
      pts.sort((a, b) => a[0] - b[0]);
      const sec = box.appendChild(document.createElement("section"));
      sec.className = "chart";
      sec.innerHTML = `<h3>Power by RPM <span class="unit">kW · each dot ½ s on the throttle · green = power band</span></h3>`;
      const band = r.band;
      const u = new uPlot({
        width, height: 220,
        scales: { x: { time: false } },
        legend: { show: false },
        cursor: { points: { show: false }, drag: { x: false, y: false } },
        axes: [
          { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { stroke: GRID, width: 1 }, values: (u, vals) => vals.map((v) => `${fmt(v)}`), label: "rpm", labelSize: 18 },
          { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { show: false }, size: 52 },
        ],
        series: [{}, { stroke: COLORS[0], width: 0, paths: () => null, points: { show: true, size: 5, fill: "#338ced99", stroke: "transparent" } }],
        hooks: {
          drawClear: [(u) => {
            const ctx = u.ctx, { left, width } = u.bbox;
            const x0 = Math.max(left, u.valToPos(band[0], "x", true)), x1 = Math.min(left + width, u.valToPos(band[1], "x", true));
            if (x1 <= x0) return;
            ctx.save();
            ctx.fillStyle = "rgba(47, 179, 122, 0.10)";
            ctx.fillRect(x0, u.bbox.top, x1 - x0, u.bbox.height);
            ctx.restore();
          }],
        },
      }, [pts.map((p) => p[0]), pts.map((p) => p[1])], sec);
      u.isScatter = true;
      this.charts.push(u);
    }

    cursor(g) {
      if (!this.map || g == null) { this.marker?.remove(); return; }
      const k = this.focus, j = this.at[k][g];
      const r = this.results[k], c = r.ride.cols, i = j < 0 ? -1 : r.i0 + j;
      if (i < 0 || c.lat?.[i] == null) { this.marker.remove(); return; }
      this.marker.setLatLng([c.lat[i], c.lon[i]]);
      if (!this.map.hasLayer(this.marker)) this.marker.addTo(this.map);
    }

    /** Back to the whole stretch on every chart. */
    resetZoom() {
      for (const u of this.charts) if (!u.isScatter) u.setScale("x", { min: u.data[0][0], max: u.data[0][u.data[0].length - 1] });
    }

    zoomed(src) {
      if (this.syncing) return;
      this.syncing = true;
      const { min, max } = src.scales.x;
      const xs = src.data[0];
      document.getElementById("hl-reset").hidden = min <= xs[0] && max >= xs[xs.length - 1];
      for (const u of this.charts) if (u !== src && !u.isScatter) u.setScale("x", { min, max });
      this.syncing = false;
    }

    resize() {
      const w = this.el.querySelector("#hl-charts").clientWidth;
      for (const u of this.charts) if (w > 0 && u.width !== w) u.setSize({ width: w, height: u.height });
      this.map?.invalidateSize();
    }
  }

  return { View, analyse, group, stretch, massOf, setMass, COLORS };
})();
