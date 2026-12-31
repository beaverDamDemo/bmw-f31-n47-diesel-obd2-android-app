/*
 * Time charts (uPlot). One chart per panel, one y-axis per chart: values in a panel always share
 * a unit. All charts share the cursor and the zoomed time range.
 */
const RideCharts = (() => {
  // Validated categorical slots (dark): blue, orange, aqua. A panel never has more than 3 series.
  const SERIES_COLORS = ["#338ced", "#e76624", "#00a888"];
  const AXIS = "#8b96a3", GRID = "#232c36";
  const HEIGHT = 170;

  /**
   * Panels in the app's logical order. Keys missing from the ride are dropped; a panel with
   * none left is not offered. Values not listed here get a panel of their own.
   */
  const PANELS = [
    { id: "speed", title: "Speed", keys: ["speed", "gps_speed_kmh"], on: true },
    { id: "rpm", title: "RPM", keys: ["rpm"], on: true },
    { id: "pedal", title: "Pedal & load", keys: ["pedal", "load"] },
    { id: "torque", title: "Torque", keys: ["torque_act", "torque_demand"] },
    { id: "boost", title: "Boost", keys: ["boost", "boost_target"], on: true },
    { id: "boost_abs", title: "Boost (absolute)", keys: ["boost_act", "boost_cmd"] },
    { id: "vgt", title: "Turbo vanes", keys: ["vgt_act", "vgt_cmd"] },
    { id: "rail", title: "Rail pressure", keys: ["rail_act", "rail_cmd", "rail"] },
    { id: "fuel", title: "Fuel rate", keys: ["fuel_rate", "fuel_calc", "fuel_est"], on: true },
    { id: "temps", title: "Coolant & oil", keys: ["coolant", "oil"], on: true },
    { id: "air_temps", title: "Air temperatures", keys: ["iat", "cac_temp", "ambient"] },
    { id: "egt", title: "Exhaust temperatures", keys: ["egt", "dpf_temp", "cat_temp"] },
    { id: "egr", title: "EGR", keys: ["egr_cmd"] },
    { id: "volt", title: "Voltage", keys: ["voltage", "ecu_voltage"] },
    { id: "alt", title: "Altitude", keys: ["phone_alt", "alt_m"] },
  ];

  function decimals(v) {
    const a = Math.abs(v);
    return a >= 100 ? 0 : a >= 10 ? 1 : 2;
  }
  function fmt(v) {
    if (v == null) return "—";
    return Number.isInteger(v) ? String(v) : v.toFixed(decimals(v));
  }
  /**
   * Values read only every few seconds (coolant, oil, intake air…) have empty cells in between;
   * fill those from the last value so the line is drawn, but leave real gaps (> MAX_BRIDGE_S).
   */
  const MAX_BRIDGE_S = 8;
  function bridge(t, vals) {
    let lastI = -1, gaps = false;
    for (let i = 0; i < vals.length && !gaps; i++) if (vals[i] == null && i > 0 && vals[i - 1] != null) gaps = true;
    if (!gaps) return vals;
    const out = vals.slice();
    for (let i = 0; i < out.length; i++) {
      if (vals[i] != null) { lastI = i; continue; }
      if (lastI < 0 || t[i] - t[lastI] > MAX_BRIDGE_S) continue;
      // Only inside a run: the next value must come soon too.
      let j = i + 1;
      while (j < vals.length && vals[j] == null && t[j] - t[lastI] <= MAX_BRIDGE_S) j++;
      if (j < vals.length && vals[j] != null && t[j] - t[lastI] <= MAX_BRIDGE_S) out[i] = vals[lastI];
    }
    return out;
  }

  /** Secondary readings of the same quantity get a dash so they read apart even when they overlap. */
  const DASHED = new Set(["gps_speed_kmh"]);

  /** Panels that have data in this ride, each with its keys filtered to the ones present. */
  function panelsFor(ride) {
    const present = new Set(ride.valueKeys);
    // Gear changes are drawn as ▲▼ on the RPM chart, not as a chart of their own.
    const used = new Set(["gear_shift"]);
    const out = [];
    for (const p of PANELS) {
      const keys = p.keys.filter((k) => present.has(k));
      p.keys.forEach((k) => used.add(k));
      if (keys.length) out.push({ ...p, keys, on: !!p.on });
    }
    for (const k of ride.valueKeys) {
      if (used.has(k)) continue;
      out.push({ id: k, title: ride.docs[k]?.name || k, keys: [k], on: false });
    }
    // Keep the app's order: sort by the first key's CSV column position.
    const pos = Object.fromEntries(ride.columns.map((c, i) => [c, i]));
    const first = (p) => Math.min(...p.keys.map((k) => pos[k]));
    // GPS columns come first in the CSV; speed still leads, altitude goes last.
    const order = (p) => (p.id === "speed" ? -1 : p.id === "alt" ? Infinity : first(p));
    return out.sort((a, b) => order(a) - order(b));
  }

  class ChartStack {
    /**
     * @param el container
     * @param handlers { onCursor(idx|null), onRange([t0,t1]|null) }
     */
    constructor(el, handlers) {
      this.el = el;
      this.handlers = handlers;
      this.charts = [];
      this.syncing = false;
      this.marks = { bands: [], ticks: [] };
      this.ro = new ResizeObserver(() => this.resize());
      this.ro.observe(el);
    }

    /**
     * Things drawn on the charts: bands = [{t0, t1, color}] on every chart (climbs, DPF
     * regenerations), ticks = [{t, dir}] gear changes on the RPM chart (▲ up, ▼ down).
     */
    setMarks(marks) {
      this.marks = marks;
      for (const { u } of this.charts) u.redraw(false);
    }

    destroy() {
      this.charts.forEach((c) => c.u.destroy());
      this.charts = [];
      this.el.innerHTML = "";
    }

    render(ride, panels) {
      const keepRange = this.charts[0] && this.currentRange();
      this.destroy();
      this.ride = ride;
      const width = this.el.clientWidth;
      for (const p of panels.filter((p) => p.on)) {
        const box = document.createElement("section");
        box.className = "chart";
        const unit = ride.docs[p.keys[0]]?.unit || "";
        const h = box.appendChild(document.createElement("h3"));
        h.textContent = p.title + " ";
        if (unit) h.appendChild(Object.assign(document.createElement("span"), { className: "unit", textContent: unit }));
        this.el.appendChild(box);
        const u = new uPlot(this.options(ride, p, width, unit), this.data(ride, p), box);
        this.charts.push({ u, panel: p });
      }
      if (keepRange) this.setRange(keepRange);
    }

    data(ride, p) {
      return [ride.t, ...p.keys.map((k) => bridge(ride.t, ride.cols[k]))];
    }

    options(ride, p, width, unit) {
      const self = this;
      return {
        width, height: HEIGHT,
        cursor: {
          sync: { key: "ride" },
          drag: { x: true, y: false },
          points: { size: 8, width: 2, stroke: "#11161c" },
        },
        scales: { x: { time: true } },
        legend: { live: true },
        axes: [
          { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { stroke: GRID, width: 1 } },
          {
            stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { show: false }, size: 52,
            values: (u, vals) => vals.map((v) => (v == null ? "" : fmt(v))),
          },
        ],
        series: [
          { value: (u, v) => (v == null ? "—" : new Date(v * 1000).toLocaleTimeString()) },
          ...p.keys.map((k, i) => ({
            label: ride.docs[k]?.name || k,
            stroke: SERIES_COLORS[i],
            width: 2,
            dash: DASHED.has(k) ? [6, 4] : undefined,
            points: { show: false },
            spanGaps: false,
            value: (u, v) => (v == null ? "—" : `${fmt(v)} ${unit}`.trim()),
          })),
        ],
        hooks: {
          drawClear: [(u) => self.drawBands(u)],
          draw: [(u) => { if (p.id === "rpm") self.drawTicks(u); }],
          setCursor: [(u) => { if (!self.syncing) self.handlers.onCursor(u.cursor.idx ?? null); }],
          setScale: [(u, key) => { if (key === "x") self.scaleChanged(u); }],
        },
      };
    }

    drawBands(u) {
      const { ctx, bbox } = u;
      ctx.save();
      for (const b of this.marks.bands) {
        const x0 = Math.max(u.valToPos(b.t0, "x", true), bbox.left);
        const x1 = Math.min(u.valToPos(b.t1, "x", true), bbox.left + bbox.width);
        if (x1 <= x0) continue;
        ctx.fillStyle = b.color;
        ctx.fillRect(x0, bbox.top, x1 - x0, bbox.height);
      }
      ctx.restore();
    }

    drawTicks(u) {
      const { ctx, bbox } = u;
      const s = devicePixelRatio, size = 5 * s;
      ctx.save();
      for (const k of this.marks.ticks) {
        const x = u.valToPos(k.t, "x", true);
        if (x < bbox.left || x > bbox.left + bbox.width) continue;
        const y = bbox.top + size + 2 * s;
        ctx.fillStyle = k.dir > 0 ? "#00a888" : "#e76624";
        ctx.beginPath();
        if (k.dir > 0) { ctx.moveTo(x, y - size); ctx.lineTo(x - size, y + size * 0.6); ctx.lineTo(x + size, y + size * 0.6); }
        else { ctx.moveTo(x, y + size); ctx.lineTo(x - size, y - size * 0.6); ctx.lineTo(x + size, y - size * 0.6); }
        ctx.fill();
      }
      ctx.restore();
    }

    /** One chart zoomed (drag) or reset (double-click): apply the same range to all others. */
    scaleChanged(src) {
      if (this.syncing) return;
      const { min, max } = src.scales.x;
      this.syncing = true;
      for (const { u } of this.charts) if (u !== src) u.setScale("x", { min, max });
      this.syncing = false;
      const t = this.ride.t;
      const full = min <= t[0] && max >= t[t.length - 1];
      this.handlers.onRange(full ? null : [min, max]);
    }

    currentRange() {
      const { min, max } = this.charts[0].u.scales.x;
      const t = this.ride.t;
      return min <= t[0] && max >= t[t.length - 1] ? null : [min, max];
    }

    /** Zoom all charts to [t0, t1], or back to the whole ride with null. */
    setRange(r) {
      const t = this.ride.t;
      const [min, max] = r || [t[0], t[t.length - 1]];
      this.syncing = true;
      for (const { u } of this.charts) u.setScale("x", { min, max });
      this.syncing = false;
    }

    /** Puts the cursor of every chart on sample i (driven by the map). */
    showIndex(i) {
      this.syncing = true;
      for (const { u } of this.charts) {
        if (i == null) { u.setCursor({ left: -10, top: -10 }); continue; }
        const left = u.valToPos(this.ride.t[i], "x");
        if (left < 0 || left > u.bbox.width / devicePixelRatio) u.setCursor({ left: -10, top: -10 });
        else u.setCursor({ left, top: u.bbox.height / devicePixelRatio / 2 });
      }
      this.syncing = false;
    }

    resize() {
      const w = this.el.clientWidth;
      for (const { u } of this.charts) if (u.width !== w) u.setSize({ width: w, height: HEIGHT });
    }
  }

  return { ChartStack, panelsFor, fmt };
})();
