/*
 * Parses a DieselScope ride CSV (see app/.../data/CsvExporter.kt).
 *
 * File layout:
 *   # DieselScope ride export – ride 12 started 2026-11-28 17:05
 *   # Car: BMW · diesel · turbo (VIN WBA…)
 *   # ...
 *   # rpm = RPM [rpm] – Engine speed ... (Standard OBD2 PID 0x0C ...)
 *   #
 *   time_iso,t_ms,t_s,lat,lon,alt_m,gps_speed_kmh,gps_acc_m,rpm,speed,...
 *   2026-11-28T17:05:00.000,1764345900000,0.0,46.05,14.50,...
 *
 * The '#' legend is the single source of names, units and descriptions, so the viewer never
 * needs its own copy of the app's value list.
 */
const RideCsv = (() => {
  // "key = Name [unit] – description (source)"; unit and the "NO DATA" note are optional.
  const LEGEND_RE = /^(\S+) = (.*?)(?: \[([^\]]*)\])?( – NO DATA IN THIS RIDE)? – (.*)$/;
  const TEXT_COLUMNS = new Set(["time_iso"]);
  // "Review – Throttle: avg 17 % pedal while moving · …" (app's end-of-ride drive review).
  const REVIEW_RE = /^Review – ([^:]+): (.*)$/;
  // "Car: BMW · diesel · turbo (VIN WBA…)"; the VIN part is optional.
  const CAR_RE = /^Car: (.*?)(?: \(VIN (\S+)\))?$/;
  // "Car + driver weight: 1680 kg" – "(default)" when it wasn't set in the app.
  const MASS_RE = /^Car \+ driver weight: (\d+) kg( \(default\))?$/;

  function parseLegendLine(line, docs) {
    const m = LEGEND_RE.exec(line);
    if (!m) return;
    let desc = m[5];
    let source = "";
    const src = /^(.*) \(([^()]*(?:\([^()]*\)[^()]*)*)\)$/.exec(desc);
    if (src) { desc = src[1]; source = src[2]; }
    docs[m[1]] = { key: m[1], name: m[2], unit: m[3] || "", description: desc, source };
  }

  /**
   * @returns {{
   *   title: string, columns: string[], docs: Object<string, object>,
   *   car: {label: string, vin: string}|null,  // null for rides exported before cars were saved
   *   carMass: {kg: number, isDefault: boolean}|null,  // null before the app wrote it
   *   review: {title: string, text: string}[],  // empty for rides exported before the review existed
   *   n: number, t: number[],            // t = unix seconds (uPlot's time unit)
   *   cols: Object<string, (number|null)[]>
   * }}
   */
  function parse(text) {
    if (text.charCodeAt(0) === 0xfeff) text = text.slice(1);
    const lines = text.split(/\r?\n/);
    const docs = {};
    const review = [];
    let title = "";
    let car = null, carMass = null;
    let i = 0;
    for (; i < lines.length; i++) {
      const line = lines[i];
      if (!line.startsWith("#")) {
        if (line.trim() === "") continue;
        break;
      }
      const body = line.replace(/^#\s?/, "");
      const rv = REVIEW_RE.exec(body);
      const cm = car ? null : CAR_RE.exec(body);
      if (!title && body.startsWith("DieselScope")) title = body;
      else if (cm) car = { label: cm[1], vin: cm[2] || "" };
      else if (MASS_RE.test(body)) { const mm = MASS_RE.exec(body); carMass = { kg: Number(mm[1]), isDefault: !!mm[2] }; }
      else if (rv) review.push({ title: rv[1], text: rv[2] });
      else parseLegendLine(body, docs);
    }
    if (i >= lines.length) throw new Error("No data table found in this file.");

    const columns = lines[i].split(",").map((c) => c.trim());
    const idx = Object.fromEntries(columns.map((c, k) => [c, k]));
    if (!("t_ms" in idx)) {
      throw new Error("This doesn't look like a DieselScope ride CSV (no t_ms column).");
    }

    const cols = {};
    for (const c of columns) if (!TEXT_COLUMNS.has(c)) cols[c] = [];

    let n = 0;
    for (i++; i < lines.length; i++) {
      const line = lines[i];
      if (line === "" || line.startsWith("#")) continue;
      const cells = line.split(",");
      if (cells.length < columns.length - 1) continue; // truncated last line
      for (const c in cols) {
        const raw = cells[idx[c]];
        const v = raw === undefined || raw === "" ? null : Number(raw);
        cols[c].push(v === null || Number.isNaN(v) ? null : v);
      }
      n++;
    }
    if (n === 0) throw new Error("The file has a header but no samples.");

    const t = cols.t_ms.map((ms) => ms / 1000);
    return { title, car, carMass, columns, docs, review, n, t, cols };
  }

  /**
   * A new CSV with only samples i0..i1 (as counted by parse), keeping the '#' legend so the app,
   * pandas and this viewer read it like any ride. [note] is added as a '#' line under the title.
   */
  function slice(text, i0, i1, note) {
    const bom = text.charCodeAt(0) === 0xfeff ? "\ufeff" : "";
    if (bom) text = text.slice(1);
    const lines = text.split(/\r?\n/);
    const out = [];
    let i = 0;
    for (; i < lines.length; i++) {
      const line = lines[i];
      if (!line.startsWith("#")) { if (line.trim() === "") continue; break; }
      out.push(line);
      if (out.length === 1 && note) out.push(`# ${note.replace(/,/g, ";")}`);
    }
    const header = lines[i];
    const nCols = header.split(",").length;
    out.push(header);
    let n = 0;
    for (i++; i < lines.length; i++) {
      const line = lines[i];
      if (line === "" || line.startsWith("#")) continue;
      if (line.split(",").length < nCols - 1) continue; // same rule as parse
      if (n >= i0 && n <= i1) out.push(line);
      if (++n > i1) break;
    }
    return bom + out.join("\n") + "\n";
  }

  return { parse, slice };
})();
