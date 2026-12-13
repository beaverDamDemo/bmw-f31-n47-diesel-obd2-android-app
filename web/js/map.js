/*
 * The ride path on a Leaflet map, coloured by one value. Emits the sample index nearest the
 * mouse so charts can follow, and shows a marker + highlighted range driven by the charts.
 */
const RideMap = (() => {
  // Single-hue sequential ramp (blue), dark -> light because the map is dark: low values
  // recede, high values stand out.
  const RAMP = ["#1b64be", "#2370cd", "#257de0", "#338ced", "#519ced", "#6aabf1", "#84b9f3",
    "#9dc8f7", "#b6d5f8", "#cce3fd"];
  const NO_VALUE = "#5b6672";
  const OUTSIDE = "#3a4550";
  /** Climbs: amber, the app's "attention" colour. */
  const HIGHLIGHT = "#ffb300";
  const PICK_RADIUS_PX = 24;

  function lerpHex(a, b, f) {
    const pa = parseInt(a.slice(1), 16), pb = parseInt(b.slice(1), 16);
    const ch = (p, s) => (p >> s) & 255;
    const mix = (s) => Math.round(ch(pa, s) + (ch(pb, s) - ch(pa, s)) * f);
    return `rgb(${mix(16)},${mix(8)},${mix(0)})`;
  }

  /** f in 0..1 -> colour along the ramp. */
  function rampColor(f) {
    const x = Math.min(Math.max(f, 0), 1) * (RAMP.length - 1);
    const i = Math.min(Math.floor(x), RAMP.length - 2);
    return lerpHex(RAMP[i], RAMP[i + 1], x - i);
  }

  const BUCKETS = 24;
  const bucketColors = Array.from({ length: BUCKETS }, (_, b) => rampColor(b / (BUCKETS - 1)));

  class RideMapView {
    constructor(el) {
      this.map = L.map(el, { preferCanvas: true, zoomControl: true });
      // Standard OSM tiles (no API key). "Dark" is the same tiles through a CSS filter
      // (.tiles-dark in style.css) so the map matches the app.
      const OSM_URL = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
      const OSM_ATTR = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors';
      const dark = L.tileLayer(OSM_URL, { maxZoom: 19, attribution: OSM_ATTR, className: "tiles-dark" });
      const osm = L.tileLayer(OSM_URL, { maxZoom: 19, attribution: OSM_ATTR });
      dark.addTo(this.map);
      L.control.layers({ Dark: dark, Streets: osm }, null, { position: "topright" }).addTo(this.map);
      L.control.scale({ imperial: false }).addTo(this.map);

      this.renderer = L.canvas({ padding: 0.5 });
      this.pathLayer = L.layerGroup().addTo(this.map);
      this.marker = L.circleMarker([0, 0], {
        radius: 7, color: "#0b0e12", weight: 2, fillColor: "#e8edf2", fillOpacity: 1,
        renderer: this.renderer, interactive: false,
      });
      this.onHover = null;   // (index|null) => void
      this.onPick = null;    // (index) => void
      this.range = null;     // [i0, i1] or null
      this.highlights = [];  // [[i0, i1]] drawn as a glow under the path (climbs)

      let pending = null;
      this.map.on("mousemove", (e) => {
        pending = e;
        if (this._raf) return;
        this._raf = requestAnimationFrame(() => {
          this._raf = null;
          this.onHover?.(this.nearest(pending.containerPoint));
        });
      });
      this.map.on("mouseout", () => this.onHover?.(null));
      this.map.on("click", (e) => {
        const i = this.nearest(e.containerPoint);
        if (i != null) this.onPick?.(i);
      });
    }

    setRide(ride) {
      this.ride = ride;
      this.range = null;
      this.highlights = [];
      this.marker.remove();
      if (!ride.gps.length) {
        this.pathLayer.clearLayers();
        this.map.setView([48.1, 11.6], 4);
        return;
      }
      const { lat, lon } = ride.cols;
      this.bounds = L.latLngBounds(ride.gps.map((i) => [lat[i], lon[i]]));
      this.map.invalidateSize();
      this.map.fitBounds(this.bounds, { padding: [24, 24] });
    }

    /** Colours the path by `key`. Returns {min, max} of that value, or null. */
    colorBy(key) {
      this.key = key;
      const ride = this.ride;
      const vals = ride.cols[key];
      const r = vals ? RideStats.range(vals, 0, ride.n - 1) : null;
      this.scale = r;
      this.redraw();
      return r;
    }

    /** Sample ranges to mark on the path (e.g. climbs). */
    setHighlights(ranges) {
      this.highlights = ranges || [];
      this.redraw();
    }

    setRange(range) {
      this.range = range;
      this.redraw();
    }

    fit() {
      if (this.bounds) this.map.fitBounds(this.bounds, { padding: [24, 24] });
    }

    redraw() {
      const ride = this.ride;
      this.pathLayer.clearLayers();
      if (!ride || !ride.gps.length) return;
      const { lat, lon } = ride.cols;
      const vals = this.key ? ride.cols[this.key] : null;
      const s = this.scale;
      const span = s && s.max > s.min ? s.max - s.min : 1;
      const [r0, r1] = this.range || [0, ride.n - 1];

      const colorOf = (i) => {
        if (i < r0 || i > r1) return OUTSIDE;
        const v = vals ? vals[i] : null;
        if (v == null || !s) return NO_VALUE;
        return bucketColors[Math.round(((v - s.min) / span) * (BUCKETS - 1))];
      };

      // A dark casing under the whole path keeps it readable over bright roads.
      const runs = [];  // {color, pts}
      const casing = [];
      let seg = [];
      let prev = -1;
      for (const i of ride.gps) {
        const p = [lat[i], lon[i]];
        const broken = prev >= 0 && ride.t[i] - ride.t[prev] > 10; // GPS lost -> don't bridge
        if (broken) { if (seg.length > 1) casing.push(seg); seg = []; }
        seg.push(p);
        if (prev >= 0 && !broken) {
          const c = colorOf(prev);
          const last = runs[runs.length - 1];
          if (last && last.color === c && last.end === prev) { last.pts.push(p); last.end = i; }
          else runs.push({ color: c, pts: [[lat[prev], lon[prev]], p], end: i });
        }
        prev = i;
      }
      if (seg.length > 1) casing.push(seg);

      const opts = { renderer: this.renderer, interactive: false, lineCap: "round", lineJoin: "round" };
      L.polyline(casing, { ...opts, color: "#05070a", weight: 7, opacity: 0.85 }).addTo(this.pathLayer);
      for (const [h0, h1] of this.highlights) {
        const pts = ride.gps.filter((i) => i >= h0 && i <= h1).map((i) => [lat[i], lon[i]]);
        if (pts.length > 1) L.polyline(pts, { ...opts, color: HIGHLIGHT, weight: 12, opacity: 0.45 }).addTo(this.pathLayer);
      }
      // Dimmed parts first so the selected range is drawn on top.
      for (const pass of [true, false]) {
        for (const run of runs) {
          if ((run.color === OUTSIDE) !== pass) continue;
          L.polyline(run.pts, { ...opts, color: run.color, weight: pass ? 3 : 4, opacity: 1 })
            .addTo(this.pathLayer);
        }
      }
    }

    /** Moves the marker to sample i (or hides it); uses the nearest fix if i has none. */
    showIndex(i) {
      const ride = this.ride;
      if (i == null || !ride || !ride.gps.length) { this.marker.remove(); return; }
      const g = ride.gps;
      let lo = 0, hi = g.length - 1;
      while (hi - lo > 1) { const m = (lo + hi) >> 1; if (g[m] <= i) lo = m; else hi = m; }
      const j = Math.abs(g[lo] - i) <= Math.abs(g[hi] - i) ? g[lo] : g[hi];
      if (Math.abs(ride.t[j] - ride.t[i]) > 10) { this.marker.remove(); return; }
      this.marker.setLatLng([ride.cols.lat[j], ride.cols.lon[j]]);
      if (!this.map.hasLayer(this.marker)) this.marker.addTo(this.map);
    }

    /** Sample index nearest a container pixel, or null if the path is too far away. */
    nearest(pt) {
      const ride = this.ride;
      if (!ride || !ride.gps.length) return null;
      const { lat, lon } = ride.cols;
      let best = null, bestD = PICK_RADIUS_PX * PICK_RADIUS_PX;
      for (const i of ride.gps) {
        const p = this.map.latLngToContainerPoint([lat[i], lon[i]]);
        const d = (p.x - pt.x) ** 2 + (p.y - pt.y) ** 2;
        if (d < bestD) { bestD = d; best = i; }
      }
      return best;
    }
  }

  return { RideMapView, rampColor, RAMP };
})();
