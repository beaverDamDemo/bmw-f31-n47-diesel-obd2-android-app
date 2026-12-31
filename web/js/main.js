/* Wires the start screen, map, charts, stats and readout together. */
(() => {
  const $ = (id) => document.getElementById(id);
  const el = {
    start: $("start"), viewer: $("viewer"), drop: $("drop"), file: $("file"), sample: $("sample"),
    error: $("error"), another: $("open-another"), title: $("ride-title"), sub: $("ride-sub"),
    colorBy: $("color-by"), rampMin: $("ramp-min"), rampMax: $("ramp-max"), rampBar: $("ramp-bar"),
    noGps: $("no-gps"), readout: $("readout"), readoutTime: $("readout-time"), readoutHint: $("readout-hint"),
    rangeLabel: $("range-label"), rangeReset: $("range-reset"), rangeOut: $("range-out"), stats: $("stats"), chips: $("chips"),
    charts: $("charts"), rangeSave: $("range-save"),
  };
  const fmt = RideCharts.fmt;

  let ride = null, panels = [], range = null; // range = [i0, i1] or null for the whole ride
  let mapView = null, chartStack = null, heatView = null;

  // ---------- views ----------

  const views = { start: el.start, viewer: el.viewer, logbook: $("logbook"), compare: $("compare"), hills: $("hills") };
  let view = "start", compareReturn = "viewer", hillReturn = "viewer";
  /** Rides of the logbook: [{name, summary, load: async () => text}]. */
  let library = [];

  function showView(name) {
    view = name;
    for (const [k, v] of Object.entries(views)) v.hidden = k !== name;
    el.another.hidden = name === "start";
    $("back-logbook").hidden = !(library.length > 1 && (name === "viewer" || name === "compare" || name === "hills"));
    if (name === "logbook") document.title = "Logbook – DieselScope";
    window.scrollTo(0, 0);
  }

  // ---------- loading ----------

  function showError(msg) {
    el.error.textContent = msg;
    el.error.hidden = false;
    if (view !== "start") showView("start");
  }

  function progress(msg) {
    const p = $("progress");
    p.textContent = msg || "";
    p.hidden = !msg;
    if (msg && view === "logbook") $("lb-title").textContent = msg; // adding rides to an open logbook
  }

  function parse(text) {
    return RideStats.prepare(RideCsv.parse(text));
  }

  function loadText(text, fileName) {
    let parsed;
    try {
      parsed = parse(text);
    } catch (e) {
      showError(`${fileName}: ${e.message || String(e)}`);
      return;
    }
    el.error.hidden = true;
    ride = parsed;
    ride.fileName = fileName;
    ride.text = text; // for "Save selection as CSV"
    range = null;
    showViewer();
  }

  function readFile(file) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result));
      reader.onerror = () => reject(new Error(`Could not read ${file.name}.`));
      reader.readAsText(file, "utf-8");
    });
  }

  /**
   * One file opens straight in the viewer; several make a logbook (added to the one open, if any).
   * Each file is read once for its summary; only the File is kept, not its contents.
   */
  async function loadFiles(fileList, { add = view === "logbook" } = {}) {
    const files = [...fileList].filter((f) => f && /\.csv$/i.test(f.name) || f?.type === "text/csv");
    if (!files.length) { if (fileList.length) showError("Those aren't CSV files."); return; }
    if (files.length === 1 && !add) {
      try { loadText(await readFile(files[0]), files[0].name); } catch (e) { showError(e.message); }
      return;
    }
    await loadMany(files.map((f) => ({ name: f.name, load: () => readFile(f) })), add);
  }

  /** Reads rides into the logbook. items: [{name, load: async () => text}] */
  async function loadMany(items, add) {
    if (view !== "start" && view !== "logbook") showView("start");
    el.error.hidden = true;
    const added = [], failed = [];
    for (const [k, f] of items.entries()) {
      progress(`Reading ${k + 1} of ${items.length}: ${f.name}…`);
      await new Promise((r) => setTimeout(r)); // let the page show the progress
      try {
        const r = parse(await f.load());
        added.push({ name: f.name, summary: RideLogbook.summarise(r, f.name), load: f.load });
      } catch (e) {
        failed.push(f.name);
      }
    }
    progress("");
    const known = new Set((add ? library : []).map((e) => `${e.name}|${e.summary.start}`));
    library = (add ? library : []).concat(added.filter((e) => !known.has(`${e.name}|${e.summary.start}`)));
    if (!library.length) { showError(`None of the files could be read as a DieselScope ride (${failed.join(", ")}).`); return; }
    logbook.setEntries(library);
    showView("logbook");
    if (failed.length) {
      const note = $("lb-title");
      note.textContent += ` · skipped ${failed.length} file(s) that couldn't be read as rides: ${failed.join(", ")}`;
    }
  }

  async function openEntry(entry) {
    try { loadText(await entry.load(), entry.name); } catch (e) { showError(e.message); }
  }

  // For js/drive.js ("Open from Google Drive").
  window.DieselScopeViewer = { loadText, loadMany, showError };

  el.file.addEventListener("change", () => { loadFiles(el.file.files, { add: false }); el.file.value = ""; });
  $("lb-add").addEventListener("change", (e) => { loadFiles(e.target.files, { add: true }); e.target.value = ""; });
  async function loadSample() {
    let text;
    try {
      const res = await fetch("sample-ride.csv");
      if (!res.ok) throw new Error(res.statusText);
      text = await res.text();
    } catch {
      showError("The sample can only be loaded from the website (not from a file opened on disk). Use “Choose files” instead.");
      return;
    }
    loadText(text, "sample-ride.csv"); // Shows its own errors.
  }
  el.sample.addEventListener("click", loadSample);
  if (location.hash === "#sample") loadSample(); // shareable demo link
  el.drop.addEventListener("keydown", (e) => {
    // Only the drop area itself; Enter on a button inside it (e.g. Google Drive) does its own thing.
    if (e.target === el.drop && (e.key === "Enter" || e.key === " ")) el.file.click();
  });

  // Drop anywhere on the page: on the logbook it adds rides, elsewhere it starts over.
  let dragDepth = 0;
  window.addEventListener("dragenter", (e) => { e.preventDefault(); dragDepth++; el.drop.classList.add("over"); });
  window.addEventListener("dragleave", () => { if (--dragDepth <= 0) { dragDepth = 0; el.drop.classList.remove("over"); } });
  window.addEventListener("dragover", (e) => e.preventDefault());
  window.addEventListener("drop", (e) => {
    e.preventDefault();
    dragDepth = 0;
    el.drop.classList.remove("over");
    loadFiles(e.dataTransfer.files);
  });

  el.another.addEventListener("click", () => showView("start"));
  $("back-logbook").addEventListener("click", () => showView("logbook"));

  // ---------- logbook & compare ----------

  const logbook = new RideLogbook.View($("logbook"), {
    onOpen: (entry) => openEntry(entry),
    onHill: (attempts, focus) => openHill(attempts, focus),
    onCompare: async (a, b) => {
      try {
        const [ra, rb] = await Promise.all([a, b].map(async (e) => Object.assign(parse(await e.load()), { fileName: e.name })));
        showCompare(ra, rb, "logbook");
      } catch (err) { showError(err.message); }
    },
  });
  const compareView = new RideCompare.View($("compare"));

  // ---------- hill climbs ----------

  const hillView = new RideHills.View($("hills"), { onBack: () => showView(hillReturn) });

  function showHill(attempts, focus, back) {
    hillReturn = back;
    showView("hills");
    hillView.show(attempts, focus);
    document.title = "Hill climb – DieselScope";
  }

  /** From the logbook: up to 8 attempts of one hill, each timed over the same road as the first. */
  async function openHill(group, focus) {
    const picked = group.slice(0, 8);
    if (focus >= picked.length) { picked[picked.length - 1] = group[focus]; focus = picked.length - 1; }
    try {
      const rides = new Map();
      for (const a of picked) {
        if (!rides.has(a.entry)) rides.set(a.entry, Object.assign(parse(await a.entry.load()), { fileName: a.entry.name }));
      }
      const ref = picked[focus].climb;
      const attempts = picked.map((a) => {
        const ride = rides.get(a.entry);
        const [i0, i1] = RideHills.stretch(ride, a.climb, ref);
        return { ride, i0, i1 };
      });
      showHill(attempts, focus, "logbook");
    } catch (err) { showError(err.message); }
  }

  function showCompare(a, b, back) {
    compareReturn = back;
    showView("compare");
    compareView.show(a, b);
    document.title = "Compare – DieselScope";
  }
  $("cmp-back").addEventListener("click", () => showView(compareReturn));

  $("compare-file").addEventListener("change", async (e) => {
    const f = e.target.files[0];
    e.target.value = "";
    if (!f || !ride) return;
    try {
      const other = Object.assign(parse(await readFile(f)), { fileName: f.name });
      const [a, b] = [ride, other].sort((x, y) => x.t[0] - y.t[0]);
      showCompare(a, b, "viewer");
    } catch (err) { showError(`${f.name}: ${err.message}`); }
  });

  // ---------- explain with a local AI ----------

  const explain = new RideExplain.View(() => {
    const [i0, i1] = range || [0, ride.n - 1];
    return { ride, i0, i1 };
  });

  // ---------- viewer ----------

  function rideTitle() {
    const m = /ride (\d+) started (.+)$/.exec(ride.title);
    if (m) return { title: `Ride ${m[1]}`, sub: m[2] };
    return { title: "Ride", sub: new Date(ride.t[0] * 1000).toLocaleString() };
  }

  function showViewer() {
    showView("viewer");
    const { title, sub } = rideTitle();
    el.title.textContent = title;
    el.sub.textContent = [ride.car?.label, sub, ride.fileName].filter(Boolean).join(" · ");
    el.sub.title = ride.car?.vin ? `VIN ${ride.car.vin}` : "";
    showReview();
    document.title = `${title} – DieselScope`;

    if (!mapView) {
      mapView = new RideMap.RideMapView($("map"));
      mapView.onHover = (i) => showAt(i);
    }
    if (!heatView) heatView = new RpmLoadMap.View($("heat-card"), $("heat"), $("heat-summary"), $("heat-tip"));
    heatView.showIndex(null);
    if (!chartStack) {
      chartStack = new RideCharts.ChartStack(el.charts, {
        onCursor: (i) => { cursor = i; mapView.showIndex(i); heatView.showIndex(i); showReadout(i); },
        onRange: (r) => setRange(r ? [RideStats.indexAt(ride, r[0]), RideStats.indexAt(ride, r[1])] : null, false),
      });
    }

    el.noGps.hidden = ride.gps.length > 0;
    mapView.setRide(ride);
    const found = RideFindings.of(ride);
    mapView.setHighlights(found.climbs.map((c) => [c.i0, c.i1]));
    buildColorSelect();
    panels = RideCharts.panelsFor(ride);
    buildChips();
    chartStack.marks = {
      bands: [
        ...found.climbs.map((c) => ({ t0: ride.t[c.i0], t1: ride.t[c.i1], color: CLIMB_BAND })),
        ...found.regens.map((r) => ({ t0: ride.t[r.i0], t1: ride.t[r.i1], color: REGEN_BAND })),
      ],
      ticks: found.shifts.map((s) => ({ t: ride.t[s.i], dir: s.dir })),
    };
    showFindings(found);
    cursor = null;
    chartStack.render(ride, panels);
    setRange(null, true);
    explain.reset();
    showReadout(null);
  }

  function name(k) { return ride.docs[k]?.name || k; }
  function unit(k) { return ride.docs[k]?.unit || ""; }

  function buildColorSelect() {
    el.colorBy.innerHTML = "";
    for (const k of ride.valueKeys) {
      el.colorBy.add(new Option(unit(k) ? `${name(k)} (${unit(k)})` : name(k), k));
    }
    const preferred = ["speed", "gps_speed_kmh", "rpm"].find((k) => ride.valueKeys.includes(k));
    if (preferred) el.colorBy.value = preferred;
    applyColor();
  }

  function applyColor() {
    const k = el.colorBy.value;
    const r = k ? mapView.colorBy(k) : null;
    el.rampMin.textContent = r ? fmt(r.min) : "";
    el.rampMax.textContent = r ? `${fmt(r.max)} ${unit(k)}`.trim() : "";
    el.rampBar.style.background = `linear-gradient(90deg, ${RideMap.RAMP.join(", ")})`;
  }
  el.colorBy.addEventListener("change", applyColor);

  function buildChips() {
    el.chips.innerHTML = "";
    for (const p of panels) {
      const b = document.createElement("button");
      b.className = "chip";
      b.textContent = p.title;
      b.setAttribute("aria-pressed", String(p.on));
      b.addEventListener("click", () => {
        p.on = !p.on;
        b.setAttribute("aria-pressed", String(p.on));
        renderCharts();
      });
      el.chips.appendChild(b);
    }
  }

  function renderCharts() {
    chartStack.render(ride, panels);
    if (!panels.some((p) => p.on)) {
      el.charts.innerHTML = '<p class="charts-empty">No charts selected. Pick some above.</p>';
    }
  }

  // ---------- range (zoom) ----------

  /** fromUser=false when the charts already show the range (they reported it). */
  function setRange(r, fromUser) {
    range = r;
    if (fromUser) chartStack.setRange(r ? [ride.t[r[0]], ride.t[r[1]]] : null);
    mapView.setRange(r);
    el.rangeReset.hidden = !r;
    el.rangeOut.hidden = !r;
    el.rangeSave.hidden = !r;
    if (r) {
      const t = (i) => new Date(ride.t[i] * 1000).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
      el.rangeLabel.textContent = `Selection ${t(r[0])} – ${t(r[1])}`;
    } else {
      el.rangeLabel.textContent = "Whole ride";
    }
    renderStats();
    explain.rangeChanged();
    heatView.setRange(ride, ...(r || [0, ride.n - 1]));
  }
  el.rangeReset.addEventListener("click", () => setRange(null, true));
  /** Twice the time around the middle of the selection; the whole ride once that covers it. */
  el.rangeOut.addEventListener("click", () => {
    if (!range) return;
    const [t0, t1] = [ride.t[range[0]], ride.t[range[1]]];
    const add = Math.max((t1 - t0) / 2, 2);
    const i0 = RideStats.indexAt(ride, t0 - add), i1 = RideStats.indexAt(ride, t1 + add);
    setRange(i0 <= 0 && i1 >= ride.n - 1 ? null : [i0, i1], true);
  });
  $("cmp-reset").addEventListener("click", () => compareView.resetZoom());
  $("hl-reset").addEventListener("click", () => hillView.resetZoom());

  /** Saves the zoomed part as its own ride CSV (same format, so the app and this viewer read it). */
  el.rangeSave.addEventListener("click", () => {
    if (!range || !ride.text) return;
    const [i0, i1] = range;
    const hms = (i) => new Date(ride.t[i] * 1000).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit", hour12: false });
    const csv = RideCsv.slice(ride.text, i0, i1, `Selection ${hms(i0)} – ${hms(i1)} of ${ride.fileName}`);
    const base = ride.fileName.replace(/\.csv$/i, "");
    const a = Object.assign(document.createElement("a"), {
      href: URL.createObjectURL(new Blob([csv], { type: "text/csv" })),
      download: `${base}_${hms(i0).replace(/:/g, "-")}_${hms(i1).replace(/:/g, "-")}.csv`,
    });
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(a.href), 10_000);
  });

  // ---------- found in the ride: climbs, gear changes, DPF regenerations ----------

  const CLIMB_BAND = "rgba(255, 179, 0, 0.13)";
  const REGEN_BAND = "rgba(239, 83, 80, 0.14)";

  function showFindings(f) {
    const parts = [];
    if (f.climbs.length) parts.push(`${f.climbs.length} climb${f.climbs.length > 1 ? "s" : ""} (amber on the charts and map, from ${f.climbSource} height)`);
    if (f.shifts.length) parts.push(`${f.shifts.length} gear changes (▲▼ on the RPM chart)`);
    for (const r of f.regens) parts.push(`DPF regeneration ${duration(ride.t[r.i1] - ride.t[r.i0])} (red on the charts)`);
    $("found-card").hidden = parts.length === 0;
    $("found-summary").textContent = parts.join(" · ");
    const list = $("climb-list");
    list.replaceChildren(...f.climbs.map((c, k) => {
      const li = document.createElement("li");
      const b = li.appendChild(document.createElement("button"));
      b.className = "climb";
      const bits = [
        `+${Math.round(c.gainM)} m over ${(c.lengthM / 1000).toFixed(1)} km (${c.gradePct.toFixed(1)} %)`,
        clock(c.durationS).join(" "),
        c.avgKmh != null ? `${Math.round(c.avgKmh)} km/h` : null,
        c.fuelL != null ? `${RideStats.fuelKey(ride) === RideFuel.KEY ? "≈ " : ""}${(c.fuelL * 1000).toFixed(0)} mL` : null,
        c.avgRpm != null ? `${Math.round(c.avgRpm)} rpm` : null,
      ].filter(Boolean);
      b.textContent = `Climb ${k + 1}: ${bits.join(" · ")}`;
      b.title = "Zoom to this climb";
      b.addEventListener("click", () => setRange([c.i0, c.i1], true));
      const go = li.appendChild(document.createElement("button"));
      go.className = "btn small";
      go.textContent = "Analyse ›";
      go.title = "Power, climb rate, power band and heat on this climb";
      go.addEventListener("click", () => showHill([{ ride, i0: c.i0, i1: c.i1 }], 0, "viewer"));
      return li;
    }));
  }

  // ---------- keyboard: step through the ride ----------

  let cursor = null;
  function showAt(i) {
    cursor = i;
    chartStack.showIndex(i);
    mapView.showIndex(i);
    heatView.showIndex(i);
    showReadout(i);
  }

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && view === "compare") { compareView.resetZoom(); return; }
    if (e.key === "Escape" && view === "hills") { hillView.resetZoom(); return; }
    if (view !== "viewer" || !ride || e.ctrlKey || e.metaKey || e.altKey) return;
    // Typing in a field keeps its keys; a focused button (e.g. after a click) doesn't use these.
    if (e.target.closest?.("input, select, textarea")) return;
    const [lo, hi] = range || [0, ride.n - 1];
    const step = e.shiftKey ? 20 : 1; // 2 samples per second: Shift = 10 s
    let i = cursor ?? lo;
    switch (e.key) {
      case "ArrowRight": i = cursor == null ? lo : Math.min(hi, i + step); break;
      case "ArrowLeft": i = cursor == null ? hi : Math.max(lo, i - step); break;
      case "Home": i = lo; break;
      case "End": i = hi; break;
      case "Escape": if (range) setRange(null, true); return;
      default: return;
    }
    e.preventDefault();
    showAt(i);
  });

  // ---------- stats ----------

  function duration(s) {
    s = Math.round(s);
    const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
    return h ? `${h} h ${String(m).padStart(2, "0")} min` : `${m} min ${String(sec).padStart(2, "0")} s`;
  }

  /** Compact clock form for tiles: "20:05" min:s, or "1:05" h:min. */
  function clock(s) {
    s = Math.round(s);
    const p = (n) => String(n).padStart(2, "0");
    return s >= 3600
      ? [`${Math.floor(s / 3600)}:${p(Math.floor((s % 3600) / 60))}`, "h:min"]
      : [`${Math.floor(s / 60)}:${p(s % 60)}`, "min:s"];
  }

  function renderStats() {
    const [i0, i1] = range || [0, ride.n - 1];
    const s = RideStats.summary(ride, i0, i1);
    const est = s.fuelEst ? " (estimated)" : "";
    showEngineSize();
    showEco(i0, i1, s);
    const tiles = [
      ["Duration", ...clock(s.durationS)],
      ["Distance", s.distKm, "km"],
      ["Avg speed", s.avgKmh, "km/h"],
      ["Max speed", s.maxKmh, "km/h"],
      [`Fuel used${est}`, s.fuelL, "L"],
      [`Consumption${est}`, s.l100, "L/100 km"],
      ["Max RPM", s.maxRpm, "rpm"],
      ["Max boost", s.maxBoost, "bar"],
      ["Max EGT", s.maxEgt, "°C"],
      ["Coolant", s.coolant ? `${Math.round(s.coolant.min)}–${Math.round(s.coolant.max)}` : null, "°C"],
    ];
    el.stats.innerHTML = "";
    for (const [label, v, u] of tiles) {
      if (v == null) continue;
      const d = document.createElement("div");
      d.className = "card stat";
      const lab = Object.assign(document.createElement("div"), { className: "label", textContent: label });
      const val = Object.assign(document.createElement("div"), {
        className: "value", textContent: typeof v === "number" ? fmt(v) : v,
      });
      if (u) val.appendChild(Object.assign(document.createElement("small"), { textContent: u }));
      d.append(lab, val);
      el.stats.appendChild(d);
    }
  }

  // ---------- saving fuel ----------

  function showEco(i0, i1, s) {
    const own = RideLogbook.summarise(ride, ride.fileName);
    const others = library.map((e) => e.summary).filter((x) => RideEco.carKey(x) === RideEco.carKey(own) && x.start !== own.start);
    $("eco-part").textContent = range ? "selected part" : "";
    RideEco.renderRide($("eco-card"), RideEco.of(ride, i0, i1), s.fuelEst, s.l100, others, range ? null : own);
  }

  // ---------- engine size (for the fuel estimate) ----------

  function showEngineSize() {
    const row = $("engine-size");
    row.hidden = !RideFuel.possible(ride);
    if (row.hidden) return;
    const { litres, source } = RideFuel.engineSize(ride);
    $("engine-l").value = litres ?? "";
    $("engine-note").textContent = !litres
      ? "This car doesn't report fuel use. Enter the engine size to estimate it."
      : `Fuel is estimated because this car doesn't report it. Expect it to be 10–15 % off.${source === "model" ? " Engine size guessed from the model; change it if it's wrong." : ""}`;
  }

  $("engine-l").addEventListener("change", async (e) => {
    const v = Number(e.target.value);
    if (e.target.value !== "" && !(v >= 0.5 && v <= 8.5)) { showEngineSize(); return; }
    RideFuel.setEngineSize(ride, v);
    const keep = range, { text, fileName } = ride;
    loadText(text, fileName);
    if (keep) setRange(keep, true);
    // Logbook lines of the same car were worked out with the old size.
    const same = (s) => s.vin === (ride.car?.vin || "") && s.car === (ride.car?.label || "Unknown car");
    for (const entry of library.filter((x) => same(x.summary))) {
      try { entry.summary = RideLogbook.summarise(parse(await entry.load()), entry.name); } catch { /* file gone: keep the old line */ }
    }
    if (library.length) logbook.setEntries(library);
  });

  // ---------- drive review (from the CSV's "# Review – …" lines) ----------

  function showReview() {
    const card = $("review-card");
    const list = $("review");
    card.hidden = !ride.review || ride.review.length === 0;
    const frag = document.createDocumentFragment();
    for (const r of ride.review || []) {
      frag.append(
        Object.assign(document.createElement("dt"), { textContent: r.title }),
        Object.assign(document.createElement("dd"), { textContent: r.text }),
      );
    }
    list.replaceChildren(frag);
  }

  // ---------- readout ----------

  let lastReadout;
  function showReadout(i) {
    if (i === lastReadout) return;
    lastReadout = i;
    el.readoutHint.hidden = i != null;
    el.readout.hidden = i == null;
    if (i == null) { el.readoutTime.textContent = ""; return; }
    const t = new Date(ride.t[i] * 1000);
    const rideS = ride.t[i] - ride.t[0];
    el.readoutTime.textContent = `${t.toLocaleTimeString()} · +${duration(rideS)}`;
    const frag = document.createDocumentFragment();
    for (const k of ride.valueKeys) {
      // Values read every few seconds: the latest reading, if it is recent.
      let v = ride.cols[k][i];
      for (let j = i - 1; v == null && j >= 0 && ride.t[i] - ride.t[j] <= 8; j--) v = ride.cols[k][j];
      const row = document.createElement("div");
      row.append(
        Object.assign(document.createElement("dt"), { textContent: name(k), title: ride.docs[k]?.description || "" }),
        Object.assign(document.createElement("dd"), { textContent: v == null ? "—" : `${fmt(v)} ${unit(k)}`.trim() }),
      );
      frag.appendChild(row);
    }
    el.readout.replaceChildren(frag);
  }
})();
