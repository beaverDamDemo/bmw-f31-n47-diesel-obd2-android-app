/* Wires the start screen, map, charts, stats and readout together. */
(() => {
  const $ = (id) => document.getElementById(id);
  const el = {
    start: $("start"), viewer: $("viewer"), drop: $("drop"), file: $("file"), sample: $("sample"),
    error: $("error"), another: $("open-another"), title: $("ride-title"), sub: $("ride-sub"),
    colorBy: $("color-by"), rampMin: $("ramp-min"), rampMax: $("ramp-max"), rampBar: $("ramp-bar"),
    noGps: $("no-gps"), readout: $("readout"), readoutTime: $("readout-time"), readoutHint: $("readout-hint"),
    rangeLabel: $("range-label"), rangeReset: $("range-reset"), stats: $("stats"), chips: $("chips"),
    charts: $("charts"),
  };
  const fmt = RideCharts.fmt;

  let ride = null, panels = [], range = null; // range = [i0, i1] or null for the whole ride
  let mapView = null, chartStack = null, heatView = null;

  // ---------- loading ----------

  function showError(msg) {
    el.error.textContent = msg;
    el.error.hidden = false;
  }

  function loadText(text, fileName) {
    let parsed;
    try {
      parsed = RideStats.prepare(RideCsv.parse(text));
    } catch (e) {
      showError(e.message || String(e));
      return;
    }
    el.error.hidden = true;
    ride = parsed;
    ride.fileName = fileName;
    range = null;
    showViewer();
  }

  function loadFile(file) {
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => loadText(String(reader.result), file.name);
    reader.onerror = () => showError("Could not read that file.");
    reader.readAsText(file, "utf-8");
  }

  // For js/drive.js ("Open from Google Drive").
  window.DieselScopeViewer = { loadText, showError };

  el.file.addEventListener("change", () => { loadFile(el.file.files[0]); el.file.value = ""; });
  async function loadSample() {
    try {
      const res = await fetch("sample-ride.csv");
      if (!res.ok) throw new Error(res.statusText);
      loadText(await res.text(), "sample-ride.csv");
    } catch {
      showError("The sample can only be loaded from the website (not from a file opened on disk). Use “Choose file” instead.");
    }
  }
  el.sample.addEventListener("click", loadSample);
  if (location.hash === "#sample") loadSample(); // shareable demo link
  el.drop.addEventListener("keydown", (e) => {
    // Only the drop area itself; Enter on a button inside it (e.g. Google Drive) does its own thing.
    if (e.target === el.drop && (e.key === "Enter" || e.key === " ")) el.file.click();
  });

  // Drop anywhere on the page, on the start screen or on top of an open ride.
  let dragDepth = 0;
  window.addEventListener("dragenter", (e) => { e.preventDefault(); dragDepth++; el.drop.classList.add("over"); });
  window.addEventListener("dragleave", () => { if (--dragDepth <= 0) { dragDepth = 0; el.drop.classList.remove("over"); } });
  window.addEventListener("dragover", (e) => e.preventDefault());
  window.addEventListener("drop", (e) => {
    e.preventDefault();
    dragDepth = 0;
    el.drop.classList.remove("over");
    loadFile(e.dataTransfer.files[0]);
  });

  el.another.addEventListener("click", () => {
    el.viewer.hidden = true;
    el.another.hidden = true;
    el.start.hidden = false;
  });

  // ---------- viewer ----------

  function rideTitle() {
    const m = /ride (\d+) started (.+)$/.exec(ride.title);
    if (m) return { title: `Ride ${m[1]}`, sub: m[2] };
    return { title: "Ride", sub: new Date(ride.t[0] * 1000).toLocaleString() };
  }

  function showViewer() {
    el.start.hidden = true;
    el.viewer.hidden = false;
    el.another.hidden = false;
    const { title, sub } = rideTitle();
    el.title.textContent = title;
    el.sub.textContent = [ride.car?.label, sub, ride.fileName].filter(Boolean).join(" · ");
    el.sub.title = ride.car?.vin ? `VIN ${ride.car.vin}` : "";
    showReview();
    document.title = `${title} – DieselScope`;

    if (!mapView) {
      mapView = new RideMap.RideMapView($("map"));
      mapView.onHover = (i) => { chartStack.showIndex(i); mapView.showIndex(i); heatView.showIndex(i); showReadout(i); };
    }
    if (!heatView) heatView = new RpmLoadMap.View($("heat-card"), $("heat"), $("heat-summary"), $("heat-tip"));
    heatView.showIndex(null);
    if (!chartStack) {
      chartStack = new RideCharts.ChartStack(el.charts, {
        onCursor: (i) => { mapView.showIndex(i); heatView.showIndex(i); showReadout(i); },
        onRange: (r) => setRange(r ? [RideStats.indexAt(ride, r[0]), RideStats.indexAt(ride, r[1])] : null, false),
      });
    }

    el.noGps.hidden = ride.gps.length > 0;
    mapView.setRide(ride);
    buildColorSelect();
    panels = RideCharts.panelsFor(ride);
    buildChips();
    chartStack.render(ride, panels);
    setRange(null, true);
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
    if (r) {
      const t = (i) => new Date(ride.t[i] * 1000).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
      el.rangeLabel.textContent = `Selection ${t(r[0])} – ${t(r[1])}`;
    } else {
      el.rangeLabel.textContent = "Whole ride";
    }
    renderStats();
    heatView.setRange(ride, ...(r || [0, ride.n - 1]));
  }
  el.rangeReset.addEventListener("click", () => setRange(null, true));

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
    const tiles = [
      ["Duration", ...clock(s.durationS)],
      ["Distance", s.distKm, "km"],
      ["Avg speed", s.avgKmh, "km/h"],
      ["Max speed", s.maxKmh, "km/h"],
      ["Fuel used", s.fuelL, "L"],
      ["Consumption", s.l100, "L/100 km"],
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
      const v = ride.cols[k][i];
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
