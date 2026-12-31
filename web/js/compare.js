/*
 * Two rides side by side. Charts are lined up by distance driven (the same spot on the road is
 * at the same x), or by time since the start; both paths are on one map.
 */
const RideCompare = (() => {
  const COLORS = ["#338ced", "#e76624"]; // ride A blue, ride B orange (validated categorical slots)
  const AXIS = "#8b96a3", GRID = "#232c36";
  const HEIGHT = 160;
  const STEP_M = 20, STEP_S = 1;
  const fmt = RideCharts.fmt;
  const mmss = (s) => { s = Math.round(s); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };

  /** Panels worth comparing; the first key either ride has is used. */
  const PANELS = [
    { title: "Speed", unit: "km/h", keys: ["speed", "gps_speed_kmh"] },
    { title: "RPM", unit: "rpm", keys: ["rpm"] },
    { title: "Pedal", unit: "%", keys: ["pedal"] },
    { title: "Load", unit: "%", keys: ["load"] },
    { title: "Boost", unit: "bar", keys: ["boost"] },
    { title: "Fuel rate", unit: "L/h", keys: ["fuel_rate", "fuel_calc", "fuel_est"] },
    { title: "Fuel now", unit: "L/100 km", keys: ["fuel_l100"] },
    { title: "Altitude", unit: "m", keys: ["phone_alt", "alt_m"] },
    { title: "Coolant", unit: "°C", keys: ["coolant"] },
  ];

  /** Index into ride for each x of the grid (nearest sample at or after x), or -1 past its end. */
  function indexGrid(axis, grid) {
    const out = new Array(grid.length);
    let j = 0;
    for (let g = 0; g < grid.length; g++) {
      while (j < axis.length - 1 && axis[j] < grid[g]) j++;
      out[g] = grid[g] > axis[axis.length - 1] ? -1 : j;
    }
    return out;
  }

  function label(ride) {
    return new Date(ride.t[0] * 1000).toLocaleString([], { weekday: "short", day: "numeric", month: "numeric", hour: "2-digit", minute: "2-digit" });
  }

  class View {
    constructor(el) {
      this.el = el;
      this.charts = [];
      this.map = null;
      this.ro = new ResizeObserver(() => this.resize());
      this.ro.observe(el.querySelector("#cmp-charts"));
      el.querySelector("#cmp-axis").addEventListener("change", (e) => { this.byDistance = e.target.value === "dist"; this.renderCharts(); });
    }

    show(a, b) {
      this.rides = [a, b];
      const canDist = a.trackM && b.trackM;
      this.byDistance = canDist;
      const sel = this.el.querySelector("#cmp-axis");
      sel.value = canDist ? "dist" : "time";
      sel.querySelector('option[value="dist"]').disabled = !canDist;
      for (const [i, r] of this.rides.entries()) {
        const tag = this.el.querySelector(`#cmp-${i ? "b" : "a"}`);
        tag.textContent = `${label(r)}${r.car ? " · " + r.car.label : ""}`;
        tag.title = r.fileName || "";
      }
      this.renderStats();
      this.renderMap();
      this.renderCharts();
    }

    renderStats() {
      const [a, b] = this.rides;
      const sa = RideStats.summary(a, 0, a.n - 1), sb = RideStats.summary(b, 0, b.n - 1);
      const fa = RideFindings.of(a), fb = RideFindings.of(b);
      const avg = (r, k) => (r.valueKeys.includes(k) ? RideStats.range(r.cols[k], 0, r.n - 1)?.avg ?? null : null);
      const max = (r, k) => (r.valueKeys.includes(k) ? RideStats.range(r.cols[k], 0, r.n - 1)?.max ?? null : null);
      const clock = (s) => { if (s == null) return null; s = Math.round(s); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };
      const est = sa.fuelEst || sb.fuelEst ? " (est.)" : "";
      const rows = [
        ["Time", sa.durationS, sb.durationS, "min:s", clock],
        ["Distance", sa.distKm, sb.distKm, "km"],
        ["Avg speed", sa.avgKmh, sb.avgKmh, "km/h"],
        ["Max speed", sa.maxKmh, sb.maxKmh, "km/h"],
        [`Fuel${est}`, sa.fuelL, sb.fuelL, "L"],
        [`Consumption${est}`, sa.l100, sb.l100, "L/100 km"],
        ["Avg RPM", avg(a, "rpm"), avg(b, "rpm"), "rpm"],
        ["Avg pedal", avg(a, "pedal"), avg(b, "pedal"), "%"],
        ["Max boost", sa.maxBoost, sb.maxBoost, "bar"],
        ["Gear changes", fa.shifts.length, fb.shifts.length, ""],
        ["Climbs", fa.climbs.length, fb.climbs.length, ""],
      ].filter(([, x, y]) => x != null || y != null);
      const tbody = this.el.querySelector("#cmp-stats tbody");
      tbody.replaceChildren(...rows.map(([name, x, y, unit, f]) => {
        const tr = document.createElement("tr");
        const show = (v) => (v == null ? "—" : f ? f(v) : fmt(v));
        let diff = "";
        if (x != null && y != null && x !== 0) {
          const d = y - x;
          diff = (d > 0 ? "+" : d < 0 ? "−" : "±") + (f ? f(Math.abs(d)) : fmt(Math.abs(d)));
          diff += unit && !f ? ` ${unit}` : "";
          if (!f && Math.abs(x) > 0) diff += `  (${d >= 0 ? "+" : "−"}${Math.abs((d / x) * 100).toFixed(0)} %)`;
        }
        tr.innerHTML = "<th></th><td class='num a'></td><td class='num b'></td><td class='num dim'></td>";
        const c = tr.children;
        c[0].textContent = name + (unit ? ` (${unit})` : "");
        c[1].textContent = show(x);
        c[2].textContent = show(y);
        c[3].textContent = diff;
        return tr;
      }));
    }

    renderMap() {
      const box = this.el.querySelector("#cmp-map");
      const anyGps = this.rides.some((r) => r.gps.length);
      box.parentElement.hidden = !anyGps;
      if (!anyGps) return;
      if (!this.map) {
        this.map = L.map(box, { preferCanvas: true });
        L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
          maxZoom: 19, className: "tiles-dark",
          attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
        }).addTo(this.map);
        this.layer = L.layerGroup().addTo(this.map);
        this.markers = COLORS.map((c) => L.circleMarker([0, 0], { radius: 7, color: "#0b0e12", weight: 2, fillColor: c, fillOpacity: 1, interactive: false }));
      }
      this.layer.clearLayers();
      const bounds = L.latLngBounds([]);
      // B first, so A (usually the reference) is on top.
      for (const k of [1, 0]) {
        const r = this.rides[k];
        const pts = r.gps.map((i) => [r.cols.lat[i], r.cols.lon[i]]);
        if (!pts.length) continue;
        pts.forEach((p) => bounds.extend(p));
        L.polyline(pts, { color: "#05070a", weight: 8, opacity: 0.8 }).addTo(this.layer);
        L.polyline(pts, { color: COLORS[k], weight: k ? 5 : 3, opacity: 1 }).addTo(this.layer);
      }
      this.map.invalidateSize();
      if (bounds.isValid()) this.map.fitBounds(bounds, { padding: [20, 20] });
    }

    renderCharts() {
      this.charts.forEach((u) => u.destroy());
      this.charts = [];
      const box = this.el.querySelector("#cmp-charts");
      box.replaceChildren();
      const [a, b] = this.rides;
      const axisOf = (r) => (this.byDistance ? r.trackM : r.t.map((t) => t - r.t[0]));
      const ax = [axisOf(a), axisOf(b)];
      const end = Math.max(ax[0][a.n - 1], ax[1][b.n - 1]);
      const step = this.byDistance ? STEP_M : STEP_S;
      const grid = [];
      for (let x = 0; x <= end; x += step) grid.push(x);
      this.grid = grid;
      this.idx = ax.map((axis) => indexGrid(axis, grid));
      const xs = this.byDistance ? grid.map((m) => m / 1000) : grid;
      const width = box.clientWidth;

      for (const p of PANELS) {
        const keys = this.rides.map((r) => p.keys.find((k) => r.valueKeys.includes(k)));
        if (!keys[0] && !keys[1]) continue;
        const series = this.rides.map((r, k) => this.idx[k].map((i) => (i < 0 || !keys[k] ? null : r.cols[keys[k]][i])));
        const sec = box.appendChild(document.createElement("section"));
        sec.className = "chart";
        sec.innerHTML = `<h3>${p.title} <span class="unit">${p.unit}</span></h3>`;
        const u = new uPlot({
          width, height: HEIGHT,
          scales: { x: { time: false } },
          cursor: { sync: { key: "cmp" }, drag: { x: true, y: false }, points: { size: 8, width: 2, stroke: "#11161c" } },
          legend: { live: true },
          axes: [
            {
              stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { stroke: GRID, width: 1 },
              values: (u, vals) => vals.map((v) => (this.byDistance ? `${fmt(v)} km` : mmss(v))),
            },
            { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { show: false }, size: 52, values: (u, vals) => vals.map((v) => (v == null ? "" : fmt(v))) },
          ],
          series: [
            { value: (u, v) => (v == null ? "—" : this.byDistance ? `${fmt(v)} km` : mmss(v)) },
            ...[0, 1].map((k) => ({
              // spanGaps: values read every few seconds (coolant) are a line, not dots.
              label: k ? "B" : "A", stroke: COLORS[k], width: 2, points: { show: false }, spanGaps: true,
              value: (u, v) => (v == null ? "—" : `${fmt(v)} ${p.unit}`),
            })),
          ],
          hooks: {
            setCursor: [(u) => this.cursor(u.cursor.idx)],
            setScale: [(u, key) => { if (key === "x") this.zoomed(u); }],
          },
        }, [xs, ...series], sec);
        this.charts.push(u);
      }
    }

    /** Markers on the map for the hovered spot. */
    cursor(g) {
      if (!this.map) return;
      this.rides.forEach((r, k) => {
        const i = g == null ? -1 : this.idx[k][g];
        const m = this.markers[k];
        if (i < 0 || !r.gps.length || r.cols.lat[i] == null) { m.remove(); return; }
        m.setLatLng([r.cols.lat[i], r.cols.lon[i]]);
        if (!this.map.hasLayer(m)) m.addTo(this.map);
      });
    }

    /** Back to the whole stretch on every chart. */
    resetZoom() {
      for (const u of this.charts) u.setScale("x", { min: u.data[0][0], max: u.data[0][u.data[0].length - 1] });
    }

    zoomed(src) {
      if (this.syncing) return;
      this.syncing = true;
      const { min, max } = src.scales.x;
      const xs = src.data[0];
      document.getElementById("cmp-reset").hidden = min <= xs[0] && max >= xs[xs.length - 1];
      for (const u of this.charts) if (u !== src) u.setScale("x", { min, max });
      this.syncing = false;
    }

    resize() {
      const w = this.el.querySelector("#cmp-charts").clientWidth;
      for (const u of this.charts) if (w > 0 && u.width !== w) u.setSize({ width: w, height: HEIGHT });
      this.map?.invalidateSize();
    }
  }

  return { View, COLORS };
})();
