/*
 * Logbook: many rides at once. Each file is read once for its summary (the ride itself is
 * dropped again, so dozens of rides fit in memory); opening or comparing reads it again.
 * Shows totals per car, consumption and speed trends, and a sortable table.
 */
const RideLogbook = (() => {
  const fmt = (v, d = 1) => (v == null ? "—" : v.toFixed(d));
  const est = (r) => (r.fuelEst ? "≈ " : ""); // estimated by this site, not measured
  const A_COLOR = "#338ced";
  const AXIS = "#8b96a3", GRID = "#232c36";

  const at = (ride, i) => [ride.cols.lat[i], ride.cols.lon[i]];

  /** One line of the logbook from a parsed + prepared ride. */
  function summarise(ride, name) {
    const s = RideStats.summary(ride, 0, ride.n - 1);
    const f = RideFindings.of(ride);
    const m = /ride (\d+) started/.exec(ride.title);
    const rpm = ride.valueKeys.includes("rpm") ? RideStats.range(ride.cols.rpm, 0, ride.n - 1) : null;
    const line = {
      name,
      rideNo: m ? Number(m[1]) : null,
      start: ride.t[0],
      car: ride.car?.label || "Unknown car",
      durationS: s.durationS,
      distKm: s.distKm,
      avgKmh: s.avgKmh,
      maxKmh: s.maxKmh,
      fuelL: s.fuelL,
      l100: s.l100,
      fuelEst: s.fuelEst,
      vin: ride.car?.vin || "",
      avgRpm: rpm?.avg ?? null,
      eco: RideEco.of(ride),
      coastPct: null, changes: null, // filled below, for sorting
      // Where the trip starts and ends, to find the same trip in other rides.
      from: ride.gps.length ? at(ride, ride.gps[0]) : null,
      to: ride.gps.length ? at(ride, ride.gps[ride.gps.length - 1]) : null,
      climbs: f.climbs.length,
      shifts: f.shifts.length,
      regens: f.regens.length,
      // For "Hill climbs": the same hill in other rides is found by where it starts and ends.
      hills: f.climbs.map((c) => ({
        start: c.start, end: c.end, t: ride.t[c.i0], i0: c.i0, i1: c.i1, gainM: c.gainM, lengthM: c.lengthM,
        gradePct: c.gradePct, durationS: c.durationS, avgKmh: c.avgKmh, entryKmh: c.entryKmh, fuelL: c.fuelL,
        climbRate: c.durationS > 0 ? c.gainM / (c.durationS / 60) : null,
      })),
    };
    line.coastPct = line.eco?.coastPct ?? null;
    line.changes = line.eco?.changes ?? null;
    return line;
  }

  function hours(s) {
    const total = Math.round(s / 60), h = Math.floor(total / 60), m = total % 60;
    return h ? `${h} h ${m} min` : `${m} min`;
  }
  function clock(s) {
    s = Math.round(s);
    const p = (n) => String(n).padStart(2, "0");
    return s >= 3600 ? `${Math.floor(s / 3600)}:${p(Math.floor((s % 3600) / 60))}:${p(s % 60)}` : `${Math.floor(s / 60)}:${p(s % 60)}`;
  }
  const dateFmt = (t) => new Date(t * 1000).toLocaleString([], { weekday: "short", day: "numeric", month: "numeric", year: "numeric", hour: "2-digit", minute: "2-digit" });

  const COLUMNS = [
    { key: "start", label: "Date", text: (r) => dateFmt(r.start) },
    { key: "car", label: "Car", text: (r) => r.car },
    { key: "durationS", label: "Time", text: (r) => clock(r.durationS), num: true },
    { key: "distKm", label: "km", text: (r) => fmt(r.distKm), num: true },
    { key: "avgKmh", label: "Avg km/h", text: (r) => fmt(r.avgKmh, 0), num: true },
    { key: "l100", label: "L/100 km", text: (r) => est(r) + fmt(r.l100), num: true },
    { key: "fuelL", label: "Fuel L", text: (r) => est(r) + fmt(r.fuelL, 2), num: true },
    { key: "coastPct", label: "No fuel %", text: (r) => fmt(r.coastPct, 0), num: true },
    { key: "changes", label: "Speed changes", text: (r) => fmt(r.changes, 0), num: true },
    { key: "avgRpm", label: "Avg rpm", text: (r) => fmt(r.avgRpm, 0), num: true },
    { key: "climbs", label: "Climbs", text: (r) => (r.climbs ? String(r.climbs) : ""), num: true },
    { key: "regens", label: "DPF regen", text: (r) => (r.regens ? "yes" : ""), num: true },
  ];

  class View {
    /**
     * @param el container (#logbook)
     * @param handlers { onOpen(entry), onCompare(entryA, entryB), onHill(attempts, focus) }
     */
    constructor(el, handlers) {
      this.el = el;
      this.handlers = handlers;
      this.entries = [];
      this.sort = { key: "start", dir: -1 };
      this.car = "";
      this.checked = new Set();
      this.charts = [];
      this.ro = new ResizeObserver(() => this.resizeCharts());
      this.ro.observe(el);
      el.querySelector("#lb-car").addEventListener("change", (e) => { this.car = e.target.value; this.render(); });
      el.querySelector("#lb-compare").addEventListener("click", () => {
        const [a, b] = this.entries.filter((e) => this.checked.has(e)).sort((x, y) => x.summary.start - y.summary.start);
        if (a && b) this.handlers.onCompare(a, b);
      });
    }

    /** entries: [{name, summary, load: async () => text}] */
    setEntries(entries) {
      this.entries = entries;
      this.checked.clear();
      const cars = [...new Set(entries.map((e) => e.summary.car))];
      if (!cars.includes(this.car)) this.car = "";
      const sel = this.el.querySelector("#lb-car");
      sel.replaceChildren(new Option("All cars", ""), ...cars.map((c) => new Option(c, c)));
      sel.value = this.car;
      sel.parentElement.hidden = cars.length < 2;
      this.render();
    }

    shown() {
      return this.entries.filter((e) => !this.car || e.summary.car === this.car);
    }

    render() {
      const list = this.shown();
      this.renderTotals(list);
      this.renderTrends(list);
      RideEco.renderTrips(this.el.querySelector("#lb-eco"), list, this.handlers.onOpen);
      this.renderHills(list);
      this.renderTable(list);
      this.updateCompare();
    }

    renderTotals(list) {
      const box = this.el.querySelector("#lb-cars");
      const byCar = new Map();
      for (const e of list) {
        const s = e.summary;
        const c = byCar.get(s.car) || { rides: 0, km: 0, s: 0, fuel: 0, fuelKm: 0, fuelEst: false, regens: 0, climbs: 0 };
        c.rides++; c.km += s.distKm || 0; c.s += s.durationS; c.regens += s.regens; c.climbs += s.climbs;
        if (s.fuelL != null && s.distKm) { c.fuel += s.fuelL; c.fuelKm += s.distKm; c.fuelEst ||= s.fuelEst; }
        byCar.set(s.car, c);
      }
      box.replaceChildren(...[...byCar].map(([car, c]) => {
        const d = document.createElement("section");
        d.className = "card lb-car";
        const rows = [
          ["Rides", String(c.rides)],
          ["Distance", `${fmt(c.km, 0)} km`],
          ["Driving", hours(c.s)],
          ["Avg speed", c.s ? `${fmt(c.km / (c.s / 3600), 0)} km/h` : "—"],
          ["Consumption", c.fuelKm > 1 ? `${est(c)}${fmt((c.fuel / c.fuelKm) * 100)} L/100 km` : "no fuel data"],
          ["Fuel", c.fuelKm > 1 ? `${est(c)}${fmt(c.fuel)} L` : "—"],
          ["Climbs", String(c.climbs)],
        ];
        if (c.regens) rows.push(["DPF regens", `${c.regens} · every ${fmt(c.km / c.regens, 0)} km`]);
        d.innerHTML = "<h2></h2><dl></dl>";
        d.querySelector("h2").textContent = car;
        d.querySelector("dl").append(...rows.flatMap(([k, v]) => [
          Object.assign(document.createElement("dt"), { textContent: k }),
          Object.assign(document.createElement("dd"), { textContent: v }),
        ]));
        return d;
      }));
    }

    /** Per-ride dots over the dates: consumption and average speed. */
    renderTrends(list) {
      this.charts.forEach((c) => c.destroy());
      this.charts = [];
      const box = this.el.querySelector("#lb-trends");
      box.replaceChildren();
      const sorted = [...list].sort((a, b) => a.summary.start - b.summary.start);
      if (sorted.length < 2) { box.hidden = true; return; }
      box.hidden = false;
      const x = sorted.map((e) => e.summary.start);
      const make = (title, unit, key) => {
        const y = sorted.map((e) => e.summary[key]);
        if (!y.some((v) => v != null)) return;
        const sec = box.appendChild(document.createElement("section"));
        sec.className = "chart";
        sec.innerHTML = `<h3>${title} <span class="unit">${unit} · one dot per ride</span></h3>`;
        const u = new uPlot({
          width: sec.clientWidth - 24, height: 150,
          scales: { x: { time: true } },
          legend: { show: false },
          cursor: { points: { size: 9 } },
          axes: [
            { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { stroke: GRID, width: 1 } },
            { stroke: AXIS, grid: { stroke: GRID, width: 1 }, ticks: { show: false }, size: 44 },
          ],
          series: [{}, { stroke: A_COLOR, width: 0, paths: () => null, points: { show: true, size: 7, fill: A_COLOR, stroke: A_COLOR } }],
        }, [x, y], sec);
        this.charts.push(u);
      };
      make("Consumption", "L/100 km", "l100");
      make("Speed changes", "lower = smoother", "changes");
      make("Average speed", "km/h", "avgKmh");
      if (!this.charts.length) box.hidden = true;
    }

    /** Every hill climbed in these rides; the same hill climbed again is ranked by climb rate. */
    renderHills(list) {
      const box = this.el.querySelector("#lb-hills");
      const groups = RideHills.group(list);
      box.hidden = !groups.length;
      if (!groups.length) return;
      const body = box.querySelector("#lb-hill-list");
      const date = (t) => new Date(t * 1000).toLocaleString([], { day: "numeric", month: "numeric", year: "2-digit", hour: "2-digit", minute: "2-digit" });
      box.querySelector("#lb-hills-note").textContent = groups.some((g) => g.attempts.length > 1)
        ? "Same hill climbed more than once: best climb rate first ★"
        : "Each hill climbed once so far: drive one again to compare";
      body.replaceChildren(...groups.map((g, n) => {
        const d = document.createElement("section");
        d.className = "card hill-card";
        const ref = g.ref;
        d.innerHTML = "<div class='hill-head'><h3></h3><span class='dim'></span><div class='spacer'></div></div><table class='lb-table hill-table'><thead><tr><th></th><th>Date</th><th class='num'>Time</th><th class='num'>m/min</th><th class='num'>Avg km/h</th><th class='num'>In km/h</th><th>Car</th></tr></thead><tbody></tbody></table>";
        d.querySelector("h3").textContent = `Hill ${n + 1}`;
        d.querySelector(".hill-head .dim").textContent =
          `+${Math.round(ref.gainM)} m over ${(ref.lengthM / 1000).toFixed(1)} km · ${ref.gradePct.toFixed(1)} % · ${g.attempts.length} attempt${g.attempts.length > 1 ? "s" : ""}`;
        if (g.attempts.length > 1) {
          const b = document.createElement("button");
          b.className = "btn small";
          b.textContent = "Overlay attempts";
          b.addEventListener("click", () => this.handlers.onHill(g.attempts, 0));
          d.querySelector(".hill-head").appendChild(b);
        }
        d.querySelector("tbody").append(...g.attempts.map((a, k) => {
          const tr = document.createElement("tr");
          tr.tabIndex = 0;
          tr.title = "Analyse this climb";
          const c = a.climb, cells = [
            k === 0 && g.attempts.length > 1 ? "★" : "",
            date(a.climb.t),
            clock(c.durationS), fmt(c.climbRate), fmt(c.avgKmh, 0), fmt(c.entryKmh, 0), a.entry.summary.car,
          ];
          cells.forEach((s, j) => tr.appendChild(Object.assign(document.createElement("td"), { textContent: s, className: j >= 2 && j <= 5 ? "num" : "" })));
          const go = () => this.handlers.onHill(g.attempts, k);
          tr.addEventListener("click", go);
          tr.addEventListener("keydown", (e) => { if (e.key === "Enter") go(); });
          return tr;
        }));
        return d;
      }));
    }

    resizeCharts() {
      for (const u of this.charts) {
        const w = u.root.parentElement.clientWidth - 24;
        if (w > 0 && u.width !== w) u.setSize({ width: w, height: 150 });
      }
    }

    renderTable(list) {
      const { key, dir } = this.sort;
      const val = (e) => e.summary[key];
      const rows = [...list].sort((a, b) => {
        const va = val(a), vb = val(b);
        if (va == null) return 1;
        if (vb == null) return -1;
        return (va < vb ? -1 : va > vb ? 1 : 0) * dir;
      });
      const table = this.el.querySelector("#lb-table");
      const head = document.createElement("tr");
      head.appendChild(Object.assign(document.createElement("th"), { title: "Tick two rides to compare them" }));
      for (const c of COLUMNS) {
        const th = document.createElement("th");
        const b = th.appendChild(document.createElement("button"));
        b.className = "th-sort";
        b.textContent = c.label + (c.key === key ? (dir > 0 ? " ▲" : " ▼") : "");
        if (c.num) th.className = "num";
        b.addEventListener("click", () => {
          this.sort = { key: c.key, dir: c.key === key ? -dir : c.key === "start" || c.num ? -1 : 1 };
          this.renderTable(this.shown());
        });
        head.appendChild(th);
      }
      const body = rows.map((e) => {
        const tr = document.createElement("tr");
        const td = tr.appendChild(document.createElement("td"));
        const cb = td.appendChild(document.createElement("input"));
        cb.type = "checkbox";
        cb.checked = this.checked.has(e);
        cb.setAttribute("aria-label", "Compare this ride");
        cb.addEventListener("click", (ev) => ev.stopPropagation());
        cb.addEventListener("change", () => {
          if (cb.checked) this.checked.add(e); else this.checked.delete(e);
          this.updateCompare();
        });
        for (const c of COLUMNS) {
          const cell = tr.appendChild(document.createElement("td"));
          cell.textContent = c.text(e.summary);
          if (c.num) cell.className = "num";
        }
        tr.tabIndex = 0;
        tr.title = e.name;
        tr.addEventListener("click", () => this.handlers.onOpen(e));
        tr.addEventListener("keydown", (ev) => { if (ev.key === "Enter") this.handlers.onOpen(e); });
        return tr;
      });
      table.replaceChildren(
        Object.assign(document.createElement("thead"), {}),
        document.createElement("tbody"),
      );
      table.tHead.appendChild(head);
      table.tBodies[0].append(...body);
    }

    updateCompare() {
      const n = [...this.checked].filter((e) => this.shown().includes(e)).length;
      const btn = this.el.querySelector("#lb-compare");
      btn.disabled = n !== 2;
      btn.textContent = n === 2 ? "Compare the 2 ticked rides" : "Tick 2 rides to compare";
      const total = this.shown().reduce((a, e) => a + (e.summary.distKm || 0), 0);
      this.el.querySelector("#lb-title").textContent =
        `${this.shown().length} rides · ${fmt(total, 0)} km`;
    }
  }

  return { View, summarise };
})();
