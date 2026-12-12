# Ideas

Ideas for later. Not started yet.

---

## 1. Support for a 2012 VW Polo 1.2 TSI

Make the app work with a second car: a petrol (TSI) VW Polo, 2012 (6R).

**Status (2026-12-12): first version done, not yet tried in the real car.** Done: diesel/petrol detection (PID 01), VIN, PID scan saved per car, petrol values (lambda measured/target, AFR, fuel trims, fuel system status, O2 after cat), fuel use from MAF + lambda, petrol Live tile order, no DPF warning on petrol, petrol demo car. Still open: see "Open questions" below.

Notes:
- The app is built for a diesel (BMW F31). A petrol engine has different values:
  - **Not on a petrol car:** DPF, diesel rail pressure, EGR and the like. Hide them or mark them "not available".
  - **New for a petrol car:** short- and long-term fuel trims (PID 06–09), O2/lambda sensors (14–1B, 24–2B), ignition timing advance (0E), throttle position (11), catalyst temperature (3C).
- **Fuel consumption is probably possible here:** from air flow (PID 10) and the stoichiometric ratio (~14.7:1) we get L/h and L/100 km. The BMW can't do this. Not sure the 1.2 TSI has a real MAF sensor (some TSI engines measure manifold pressure instead); many VW engine computers still report a calculated value in PID 10. If the Polo doesn't answer PID 10, a fallback is air mass from absolute load (PID 43) × engine size (1.2 L) × rpm.
- Boost: the TSI is turbocharged, so MAP (0B) minus baro (33) should give boost, as on the BMW.
- The BMW-only parts (BMW module scan, BMW link test) must not show for VW, or need a VW version (VAG UDS / KWP2000 would be a separate, bigger project).
- Possibly a "car profile" setting: pick the car, or detect it from the VIN (Mode 09 PID 02). Each profile says which values and screens to show.
- Keep separate ride history / statistics per car.
- The PID scan already records what the car answers; that can be the basis for knowing what the Polo supports.

### Ignition timing and air-fuel ratio
- **Ignition timing: almost certain.** PID 0E (timing advance, ° before TDC) is in the basic set nearly every petrol OBD2 car reports. Not available over standard OBD2: knock retard per cylinder. That is VW-specific data in the engine ECU, so it would need the separate VAG project above.
- **Air-fuel ratio: very likely, as lambda.** The 1.2 TSI should have a wideband O2 sensor before the catalyst. Look for:
  - PID 34 (sensor 1 lambda + current) or PID 24 (lambda + voltage): **measured** lambda
  - PID 44: **commanded** (target) lambda
  - AFR = lambda × ~14.7 for petrol (a bit lower with E10)
  - Show target vs measured side by side. At full load / high boost a TSI runs rich (lambda < 1) to protect the engine, which should be clearly visible.
- **Fallback:** short- and long-term fuel trims (PID 06 / 07) are almost certain. They show how much the ECU is correcting the mixture, not the ratio itself.
- **Better fuel consumption:** with MAF and measured lambda, fuel flow = MAF ÷ (14.7 × lambda). More accurate than assuming 14.7:1 all the time, especially under load.

Open questions:
- Pedal scaling: the BMW pedal sensor reads 14.5 % released / 80 % floored, and the app rescales that to 0–100 %. Check the Polo's raw values (Data tab) and add per-car scaling if they differ.
- Compare the app's calculated L/100 km with the Polo's dashboard reading over a full tank.
- Which values does the Polo actually answer? (In the terminal: `0100`, `0120`, `0140`. Look for 0E, 24–2B, 34–3B, 44.) Do one PID scan in the Polo and save the diagnostic report first.
- Does the same ELM327 adapter work fine with the Polo (CAN, ISO 15765-4)?

---

## 2. Detect uphill sections and log how they were driven

The app automatically finds **long enough uphill sections** during a ride, saves data about each one, and keeps a log of them, so I can compare how I drove a given hill and what the result was.

**Goal:** find out which way of driving uphill uses the least fuel (needs the Polo: the BMW gives no fuel data over standard OBD2, unless it answers PID A2, injection quantity, which is worth checking in its scan).

### Plan (2026-12-12)

1. **Phone barometer altitude** (done): recorded as `phone_alt` while connected. About 10× more precise for height changes than GPS altitude (±10 m) or the car's baro PID (~8 m steps).
2. **Climb detection + climb log** (done): after every ride (and once for older rides) the app finds climbs: ≥ 30 m up, ≥ 500 m long, ≥ 3 % average (`data/ClimbDetector.kt`). Altitude is taken as a function of distance driven, smoothed, and a climb only ends when the road drops a few metres, so flat bits don't split it. Each climb stores time, fuel (mL), entry/exit/min speed, RPM, pedal, load, full-throttle time, RPM per km/h (gear), share of time running rich, ignition timing, intake air, time stopped. Climbs with the same start and end (±250 m) are the same **hill**; hills can be renamed. Rides tab → **Climbs** shows the log per hill with the least-fuel attempt marked; the ride page lists its climbs and shades them on the charts, the route and an altitude chart.
3. **Compare screen per hill** (done, except the map elevation profile): Rides tab → Climbs → tap a hill. Charts with one dot per attempt (fuel vs time, fuel vs average RPM, fuel vs average pedal; time instead of fuel without fuel data), coloured by gear group (RPM per km/h clusters), tap a dot for details and "Open this ride"; ranking by adjusted fuel (`data/HillComparison.kt`, engine efficiency 25 %, petrol 32 MJ/L, car + driver weight is a setting on the screen, default 1250 kg).
   - Fuel vs time, one dot per attempt (bottom-left = better). Shows the trade-off: how many seconds each saved millilitre costs.
   - Fuel vs average RPM, coloured by gear: answers "5th almost full vs 6th full".
   - Correct fuel for momentum: entering fast and leaving slow is "free" energy (½·m·(v_in² − v_out²)), so attempts with different entry/exit speeds can be compared fairly.
   - Mark attempts with stops (traffic) and leave them out of the comparison.
   - **Fixed hill profile from offline map elevation** (not done yet: needs downloading and reading elevation map files on the phone, a separate piece of work) (decided 2026-12-12: offline data, not an online service, so routes never leave the phone). Once per hill, look up the ground height along the climb from an elevation dataset (e.g. Copernicus DEM / EU-DEM, ~25–30 m grid, ±5–10 m) downloaded once for the area (a few hundred MB per country; let the user pick the area). Every attempt on that hill is then measured against the same height gain, length and grade, so only the driving differs. The barometer stays the source for *finding* climbs: map elevation is ground height, not road height, and can be 10–50 m off on bridges, in tunnels and in cuttings. If the map profile and the barometer disagree a lot over a stretch, trust the barometer there.
4. **Efficiency map** (done 2026-12-12: Rides tab → **Efficiency**, `data/EfficiencyMap.kt`; cells of 250 rpm × 10 % load up to 6500 rpm, shown from 1 minute of data; per-ride sums stored without the mass so the weight setting applies instantly; CdA 0.65 m² and rolling 0.012 are fixed in code for now). Fills up with Polo driving. Shows where the engine turns fuel into motion most efficiently, from all driving, not only climbs – like the efficiency maps carmakers measure on a test bench, but from my own drives.
   - **Fuel in** (twice a second): calculated fuel flow × 32 MJ/L (e.g. 5 L/h ≈ 44 kW of fuel energy).
   - **Work out at the wheels**, estimated from physics:
     - climbing: mass × g × speed × grade (grade from the barometer)
     - accelerating: mass × acceleration × speed
     - air resistance: ½ × air density × CdA × speed³ (Polo CdA ≈ 0.65 m²)
     - rolling resistance: ≈ 0.012 × mass × g × speed
   - **Efficiency = wheel power ÷ fuel power.** Petrol engine: typically 15–30 % under load, much lower at light load, 0 % at idle.
   - **Display:** the existing RPM × load heat map, each cell coloured by average efficiency instead of time spent; cells with too little data stay grey. Expected for the 1.2 TSI: best around 1800–3000 rpm at high load; worse at low load (throttle losses), very high RPM (friction) and full boost (enrichment).
   - **Use:** answers "5th almost full vs 6th full" for any situation: look up both RPM/load points and compare the cells.
   - **Limits:** single moments are noisy (GPS, barometer, fuel figure, acceleration), so only averages over many minutes per cell count. Absolute % depends on the guessed mass, CdA and rolling resistance (24 % could be 21–27 %), but which cells are better should hold. Polo only (needs fuel data). Only moments on the pedal count; braking and coasting (fuel cut) are skipped.

**How to drive the experiment:** same hill, warm engine, same entry speed, change one thing per attempt (e.g. 4th at 3000 rpm / 5th at 2000 rpm with lots of pedal / 6th at 1500 rpm floored). The calculated fuel may be a few % off in absolute terms, but the same way every time, so comparisons hold.

The original notes below are what each climb could save; most of it is now in step 2.

### Detection
- Use **GPS altitude** (`alt_m`, already recorded) and/or **barometric pressure** (`baro`, PID 33, already polled; ~0.12 hPa per metre, so slow but steadier than GPS altitude).
- Smooth the altitude (GPS altitude is noisy) and look for a section where the climb is steady:
  - minimum climb, e.g. ≥ 30–50 m of height gain
  - minimum length, e.g. ≥ 500 m – 1 km
  - average grade over e.g. 3 %
  - short flat parts / small dips inside the climb are allowed
- Thresholds should be settings, as the right values are not known yet.
- Ideally recognise **the same hill again** (start and end GPS position within some radius), so attempts can be compared side by side.

### What to save per uphill (BMW, no fuel consumption)
Main:
- **Time to climb** (start to end) and the height gain, distance and average grade
- Date and time, start and end GPS position, name of the hill (auto by number, rename by hand)

Also, if they fit:
- Average and minimum speed; speed at the start and at the end (did I lose or gain speed?)
- Gears used and time in each gear, number of shifts (gear tracking already exists)
- Average and max RPM; time spent in each RPM range
- Average and max engine load; average accelerator / throttle position
- Average and max boost
- Coolant and oil temperature at the start and at the end
- Outdoor (intake) air temperature
- Stops or slow traffic in the climb (so a bad attempt because of traffic can be marked or left out of comparisons)
- Estimated average power needed: mass × g × climb / time (+ change in kinetic energy). Needs the car's mass as a setting. A rough comparison between attempts, not an exact number.

### For a car with fuel data (e.g. the Polo, see idea 1)
- Fuel used for the climb (L) and L/100 km for the climb

### Log / UI
- A list of uphills (e.g. a new tab or a part of the ride history): hill name, date, time, average speed, gear(s).
- For one hill: all attempts sorted by time, best one highlighted, with the values above side by side.
- Also show the uphill on the ride in the ride viewer (web) and in the CSV/export.
