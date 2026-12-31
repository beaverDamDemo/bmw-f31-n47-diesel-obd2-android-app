/*
 * Estimated fuel flow for petrol rides without an air flow sensor (MAF) or fuel rate reading,
 * e.g. VW 1.2 TSI. Adds a "fuel_est" column [L/h] that the rest of the site uses like the car's own.
 *
 * Air per intake stroke = engine size × air density in the intake manifold (pressure and
 * temperature) × filling; fuel = air ÷ (14.7 × lambda), and none while coasting (fuel cut).
 * The filling curve was fitted to the absolute load (PID 0x43) of a real 1.2 TSI ride; a car that
 * reports absolute load itself is corrected to its own readings.
 */
const RideFuel = (() => {
  const KEY = "fuel_est";
  const STOICH_AFR = 14.7, DENSITY_G_PER_L = 745, FUEL_CUT_LAMBDA = 1.6; // as in the app's FuelCalc
  const R_AIR = 287.05;          // J/(kg·K)
  const ABS_LOAD_G_PER_L = 1.184; // air density that absolute load is defined against
  const HOLD_S = 3, HOLD_TEMP_S = 10;
  const MIN_PAIRS = 50;          // readings needed before the filling is corrected

  const sizeKey = (ride) => `dieselscope.engineL.${ride.car?.vin || ride.car?.label || "unknown"}`;
  const filling = (mapBar) => Math.min(0.95, 0.83 + 0.1 * mapBar);
  /** Air in the cylinders per litre of engine size and intake stroke, g, from pressure and temperature. */
  const airFromMap = (mapBar, iatC) => (filling(mapBar) * mapBar * 1e5) / (R_AIR * (iatC + 273.15));

  /** {litres, source}: your setting, else a guess for known models, else null. */
  function engineSize(ride) {
    const own = Number(localStorage.getItem(sizeKey(ride)));
    if (own > 0) return { litres: own, source: "yours" };
    // Polo 6R with a petrol turbo: nearly always the 1.2 TSI (the GTI is a 1.4).
    if (/^WVWZZZ6R/.test(ride.car?.vin || "") && /petrol · turbo/i.test(ride.car?.label || "")) return { litres: 1.2, source: "model" };
    return { litres: null, source: "unknown" };
  }
  function setEngineSize(ride, litres) {
    if (litres > 0) localStorage.setItem(sizeKey(ride), String(litres));
    else localStorage.removeItem(sizeKey(ride));
  }

  /** Could fuel be estimated for this ride, given the engine size? */
  function possible(ride) {
    const has = (k) => ride.valueKeys.includes(k);
    return !has("fuel_rate") && !has("fuel_calc") && has("rpm")
      && ((has("map") && has("iat")) || has("abs_load")) && RideFacts.engine(ride) === "petrol";
  }

  /** The column with gaps up to [s] seconds filled from the last reading. */
  function held(ride, key, s) {
    const src = ride.cols[key];
    if (!src) return new Array(ride.n).fill(null);
    let last = -1;
    return src.map((v, i) => {
      if (v != null) { last = i; return v; }
      return last >= 0 && ride.t[i] - ride.t[last] <= s ? src[last] : null;
    });
  }

  /** How this car's absolute load compares with the MAP calculation (median at steady pressure). */
  function correction(ride) {
    const { map, iat, abs_load: abs } = ride.cols;
    if (!map || !iat || !abs) return 1;
    const ratios = [];
    for (let i = 2; i < ride.n; i++) {
      if (abs[i] == null || map[i] == null || iat[i] == null || map[i - 2] == null) continue;
      if (Math.abs(map[i] - map[i - 2]) > 0.03) continue;
      const air = airFromMap(map[i], iat[i]);
      if (air > 0) ratios.push(((abs[i] / 100) * ABS_LOAD_G_PER_L) / air);
    }
    if (ratios.length < MIN_PAIRS) return 1;
    const m = ratios.sort((a, b) => a - b)[ratios.length >> 1];
    return m > 0.7 && m < 1.3 ? m : 1; // further off: absolute load isn't trustworthy on this car
  }

  /** Adds the estimate to a prepared ride, if it is needed and the engine size is known. */
  function apply(ride) {
    if (!possible(ride)) return;
    const { litres } = engineSize(ride);
    if (!litres) return;
    const [rpm, map, abs, lam, cmd] = ["rpm", "map", "abs_load", "lambda", "lambda_cmd"].map((k) => held(ride, k, HOLD_S));
    const iat = held(ride, "iat", HOLD_TEMP_S), lamV = held(ride, "lambda_v", HOLD_S);
    const k = correction(ride);
    const ok = (l) => l != null && l >= 0.6 && l <= FUEL_CUT_LAMBDA;
    const out = new Array(ride.n).fill(null);
    for (let i = 0; i < ride.n; i++) {
      if (rpm[i] == null) continue;
      const perL = map[i] != null && iat[i] != null ? k * airFromMap(map[i], iat[i])
        : abs[i] != null ? (abs[i] / 100) * ABS_LOAD_G_PER_L : null;
      if (perL == null) continue;
      const measured = lam[i] ?? lamV[i];
      if (rpm[i] <= 0 || (measured != null && measured > FUEL_CUT_LAMBDA)) { out[i] = 0; continue; }
      const lambda = ok(measured) ? measured : ok(cmd[i]) ? cmd[i] : 1;
      const airGs = (perL * litres * rpm[i]) / 120; // four-stroke: one filling every two turns
      out[i] = ((airGs / (STOICH_AFR * lambda)) * 3600) / DENSITY_G_PER_L;
    }
    if (!out.some((v) => v != null)) return;
    ride.cols[KEY] = out;
    ride.columns.push(KEY);
    ride.valueKeys.push(KEY);
    ride.docs[KEY] = {
      key: KEY, name: "Fuel (estimated)", unit: "L/h",
      description: `Estimated from intake pressure, intake temperature, RPM, lambda and an engine size of ${litres} L. Not measured by the car.`,
      source: "Calculated by this website",
    };
  }

  return { KEY, apply, possible, engineSize, setEngineSize };
})();
