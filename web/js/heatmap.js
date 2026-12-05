/*
 * RPM × load heat map: how much time the engine spent in each 100 rpm × 10 % load cell.
 * Same grid and rules as the app (app/.../data/RpmLoadGrid.kt), so both show the same picture:
 * each sample counts for the time until the next one (max 2 s), engine below 400 rpm is ignored.
 */
const RpmLoadMap = (() => {
  const RPM_MIN = 500, RPM_STEP = 100, RPM_BINS = 45;
  const LOAD_STEP = 10, LOAD_BINS = 10;
  const RPM_MAX = RPM_MIN + RPM_STEP * RPM_BINS;
  const MIN_RPM = 400;
  const ACCENT = [79, 195, 247]; // --accent
  const DOT = "#ffc547";

  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  const rpmBin = (r) => clamp(Math.floor((r - RPM_MIN) / RPM_STEP), 0, RPM_BINS - 1);
  const loadBin = (l) => clamp(Math.floor(l / LOAD_STEP), 0, LOAD_BINS - 1);
  const rpmLabel = (b) => `${RPM_MIN + b * RPM_STEP}–${RPM_MIN + (b + 1) * RPM_STEP} rpm`;
  const loadLabel = (b) => `${b * LOAD_STEP}–${(b + 1) * LOAD_STEP} % load`;

  function duration(s) {
    s = Math.round(s);
    const m = Math.floor(s / 60), sec = s % 60;
    return m >= 60 ? `${Math.floor(m / 60)} h ${String(m % 60).padStart(2, "0")} min` : m ? `${m} min ${String(sec).padStart(2, "0")} s` : `${sec} s`;
  }

  /** True when the ride has the two columns the map needs. */
  function available(ride) {
    const has = (k) => ride.cols[k] && ride.cols[k].some((v) => v != null);
    return has("rpm") && has("load");
  }

  /** Seconds per cell for samples i0..i1. cells[load * RPM_BINS + rpm]. */
  function compute(ride, i0, i1) {
    const rpm = ride.cols.rpm, load = ride.cols.load;
    const cells = new Float64Array(RPM_BINS * LOAD_BINS);
    let total = 0;
    for (let i = i0; i <= i1; i++) {
      const r = rpm[i], l = load[i];
      if (r == null || l == null || r < MIN_RPM || i + 1 >= ride.n) continue;
      const dt = clamp(ride.t[i + 1] - ride.t[i], 0, 2);
      cells[loadBin(l) * RPM_BINS + rpmBin(r)] += dt;
      total += dt;
    }
    return { cells, total };
  }

  function summary(grid) {
    if (grid.total <= 0) return "No RPM and load data in this part of the ride.";
    let best = 0, high = 0;
    grid.cells.forEach((s, i) => {
      if (s > grid.cells[best]) best = i;
      if (Math.floor(i / RPM_BINS) >= 8) high += s;
    });
    const pct = (s) => Math.round((s / grid.total) * 100);
    return `Most time: ${rpmLabel(best % RPM_BINS)} at ${loadLabel(Math.floor(best / RPM_BINS))} ` +
      `(${pct(grid.cells[best])} %) · 80 %+ load: ${pct(high)} % of the time`;
  }

  class View {
    constructor(card, canvas, summaryEl, tipEl) {
      Object.assign(this, { card, canvas, summaryEl, tipEl });
      this.ride = null;
      this.grid = null;
      this.dot = null; // sample index shown as the dot
      this.hoverCell = null;
      new ResizeObserver(() => this.draw()).observe(canvas);
      canvas.addEventListener("mousemove", (e) => this.onMove(e));
      canvas.addEventListener("mouseleave", () => { this.hoverCell = null; this.tipEl.hidden = true; this.draw(); });
    }

    /** Recalculates for samples i0..i1 (the chart zoom), or hides the card if there is no data. */
    setRange(ride, i0, i1) {
      this.ride = ride;
      this.card.hidden = !available(ride);
      if (this.card.hidden) return;
      this.grid = compute(ride, i0, i1);
      this.summaryEl.textContent = summary(this.grid);
      this.draw();
    }

    /** Puts the dot at the operating point of sample i (null = no dot). */
    showIndex(i) {
      if (i === this.dot) return;
      this.dot = i;
      this.draw();
    }

    layout() {
      const left = 34, bottom = 18, top = 4, right = 4;
      const w = this.canvas.clientWidth, h = this.canvas.clientHeight;
      return { left, top, w, h, pw: w - left - right, ph: h - top - bottom };
    }

    onMove(e) {
      if (!this.grid || this.grid.total <= 0) return;
      const L = this.layout();
      const rect = this.canvas.getBoundingClientRect();
      const x = e.clientX - rect.left - L.left, y = e.clientY - rect.top - L.top;
      if (x < 0 || y < 0 || x >= L.pw || y >= L.ph) {
        this.hoverCell = null;
        this.tipEl.hidden = true;
        this.draw();
        return;
      }
      const r = Math.floor((x / L.pw) * RPM_BINS);
      const l = LOAD_BINS - 1 - Math.floor((y / L.ph) * LOAD_BINS);
      this.hoverCell = [r, l];
      const s = this.grid.cells[l * RPM_BINS + r];
      this.tipEl.textContent = `${rpmLabel(r)} · ${loadLabel(l)} · ${s > 0 ? `${duration(s)} (${Math.round((s / this.grid.total) * 100)} %)` : "never"}`;
      this.tipEl.hidden = false;
      this.tipEl.style.left = `${clamp(e.clientX - rect.left + 12, 0, rect.width - this.tipEl.offsetWidth)}px`;
      this.tipEl.style.top = `${e.clientY - rect.top - 30}px`;
      this.draw();
    }

    draw() {
      const c = this.canvas;
      if (!this.grid || this.card.hidden) return;
      const dpr = window.devicePixelRatio || 1;
      const L = this.layout();
      if (L.pw <= 0 || L.ph <= 0) return;
      c.width = Math.round(L.w * dpr);
      c.height = Math.round(L.h * dpr);
      const g = c.getContext("2d");
      g.setTransform(dpr, 0, 0, dpr, 0, 0);
      g.clearRect(0, 0, L.w, L.h);
      const cw = L.pw / RPM_BINS, ch = L.ph / LOAD_BINS;
      const max = Math.max(...this.grid.cells);

      // Cells: brightness = sqrt(time / busiest cell), so short visits still show.
      for (let l = 0; l < LOAD_BINS; l++) {
        for (let r = 0; r < RPM_BINS; r++) {
          const x = L.left + r * cw, y = L.top + L.ph - (l + 1) * ch;
          g.strokeStyle = "rgba(35, 44, 54, 0.6)";
          g.lineWidth = 1;
          g.strokeRect(x + 0.5, y + 0.5, cw - 1, ch - 1);
          const s = this.grid.cells[l * RPM_BINS + r];
          if (s > 0 && max > 0) {
            const a = 0.12 + 0.88 * Math.sqrt(s / max);
            g.fillStyle = `rgba(${ACCENT.join(",")}, ${a.toFixed(3)})`;
            g.fillRect(x + 1, y + 1, cw - 2, ch - 2);
          }
          if (this.hoverCell && this.hoverCell[0] === r && this.hoverCell[1] === l) {
            g.strokeStyle = "#e8edf2";
            g.lineWidth = 1.5;
            g.strokeRect(x + 1, y + 1, cw - 2, ch - 2);
          }
        }
      }

      // Axes.
      g.fillStyle = "#8b96a3";
      g.font = "11px system-ui, sans-serif";
      g.textBaseline = "middle";
      g.textAlign = "right";
      for (const load of [0, 50, 100]) {
        const y = clamp(L.top + L.ph - (load / 100) * L.ph, L.top + 6, L.top + L.ph - 6);
        g.fillText(`${load}%`, L.left - 5, y);
      }
      g.textAlign = "center";
      g.textBaseline = "top";
      for (let rpm = 1000; rpm <= RPM_MAX; rpm += 1000) {
        const x = L.left + ((rpm - RPM_MIN) / (RPM_MAX - RPM_MIN)) * L.pw;
        g.fillText(`${rpm / 1000}k`, Math.min(x, L.w - 10), L.top + L.ph + 4);
      }

      // Operating point at the cursor.
      const i = this.dot;
      const rpm = i != null ? this.ride.cols.rpm[i] : null;
      const load = i != null ? this.ride.cols.load[i] : null;
      if (rpm != null && load != null && rpm >= MIN_RPM) {
        const x = L.left + clamp((rpm - RPM_MIN) / (RPM_MAX - RPM_MIN), 0, 1) * L.pw;
        const y = L.top + L.ph - clamp(load / 100, 0, 1) * L.ph;
        g.fillStyle = "rgba(255, 197, 71, 0.25)";
        g.beginPath(); g.arc(x, y, 12, 0, Math.PI * 2); g.fill();
        g.fillStyle = DOT;
        g.beginPath(); g.arc(x, y, 6, 0, Math.PI * 2); g.fill();
        g.strokeStyle = "#fff";
        g.lineWidth = 2;
        g.stroke();
      }
    }
  }

  return { View, available, compute, summary };
})();
