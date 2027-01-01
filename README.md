# DieselScope

OBD2 diesel monitor for Android (Kotlin + Jetpack Compose), built for a BMW 320d F31 (N47) with an ELM327 Bluetooth Classic adapter.
Original idea: [ideja.md](ideja.md).

## Open, build, run
1. Android Studio → **File → Open** → this folder (`xtodo obd2 bmw f31`).
2. Wait for Gradle sync, plug in the phone (USB debugging on), press **Run**.
3. On first start allow **Nearby devices** (Bluetooth), **Location** and **Notifications**.
4. Pair the ELM327 in Android Bluetooth settings first (PIN usually `1234` or `0000`).
5. In the app: **Connect** → pick the adapter. Or pick **Demo mode** to try everything without a car.

Min Android 12 (API 31), target API 37.

## What works now
| Tab | Features |
|---|---|
| **Live** | 8 values: RPM, speed, accelerator pedal %, engine load %, boost (bar), coolant, MAF, intake air temp. A line under them shows battery V, fuel rate, rail pressure, EGR, oil and ambient temp when the car supports them. Portrait = 2 columns, landscape = 4 columns. Screen stays on while connected. |
| **Crash log** | A crash is saved to a file; the next start shows "The app crashed last time" with a button to save the report. |
| **Explanations** | Tap any value (Live tile, the small line, a Data row, a ride chart title) for what it means, where it comes from (OBD2 PID) and its CSV column. Every CSV export starts with the same explanations as `#` lines (pandas: `read_csv(path, comment="#")`). Texts live in `obd/ValueDocs.kt`. |
| **Recording** | Fully **automatic**, no buttons: starts when the car moves (≥5 km/h for 2 s), stops after standing still for 1/3/5/10 min (App tab) or when the engine is switched off; the standing tail is cut off. The Live tab shows whether a ride is being recorded (blinking REC, time, distance, gear changes). Saves **2 samples per second** with GPS position. Keeps running with the screen off (foreground service + notification with a Disconnect action). When a ride ends: "Ride saved" prompt (or notification if the app is in the background) with **Save to…**. |
| **RPM × load map** | Heat map of time spent per 100 rpm × 10 % load cell (`data/RpmLoadGrid.kt`): on every ride page, and on the Live tab via the **Map** button (since connecting, with a dot at the current operating point). |
| **Rev counter** | Live tab → **RPM**: only a rev counter, as large as the screen allows. The button in its corner goes through 29 looks (gold with black scale, Porsche 935 "Moby Dick", Lamborghini, Ferrari, Porsche 911, Porsche 962, 1985 Formula 1, Ferrari F40 and F50, Bugatti EB110, needle with LEDs, digital cockpit, LED rings, and from the motorbike game Stack, Dragon eye, Volcano, Comet, Night racer, Aurora and Miami neon…); the choice is remembered. Diesel: scale to 5000 or 5500 rpm, yellow from 3000, red from 4000. Petrol: scale to 7000, yellow from 4500, red from 6000. Set the real red line of a car under App tab → Your cars. Looks: `ui/RpmStyle.kt`, drawing: `ui/RpmGaugeDrawing.kt` and `ui/RpmGaugeGame.kt`. |
| **Around the rev counter** | The needle sweeps once after connecting. Bottom left a boost dial with the highest boost since connecting (amber), bottom right one value: tap for speed, estimated gear, outside temperature, coolant, trip time or nothing. The dial is blue while the engine is cold and dims after sunset (☾ button: auto/off). The estimated gear is also drawn on all 29 dials (`ui/RpmGaugeGear.kt`), "–" when unsure. Gears are learned from the car's own rides, rpm ÷ speed (`data/GearTable.kt`). Drawing: `ui/GaugeExtras.kt`. |
| **Ride picture** | Ride page → **Share a ride picture**: route shape, date, distance, time, metres climbed, top boost and the chosen rev counter at the ride's highest revs. Everything within 1 km of the start and end is left out (`data/SharedRoute.kt`); top speed only when ticked; never the VIN or the time of day. |
| **Badges** | **Rides tab → Badges:** records (longest drive, highest point, coldest start, smoothest drive…) and 19 badges; new ones are shown when the ride ends. None rewards speed. Demo rides don't count; earned badges stay when a ride is deleted (`data/Badges.kt`). |
| **Older cars** | Petrol cars from ~2001 on work too, also over the slow K-line connection (needs an adapter that supports it; many cheap clones don't). There RPM and speed are read every cycle and the rest in turns (`obd/SlowPoller.kt`). A car without a VIN is recognised by the values it offers (`CarIdentity.signature`). App tab → **Your cars**: name, weight and red line per car. Try it with "Demo mode – older petrol car". Not tested on a real older car yet. |
| **DPF regeneration** | Warning on the Live tab (and in the connection notification) while a regeneration is most likely running: catalyst temperature (PID 0x3C – the N47 doesn't report the DPF temperature) above 500 °C for 30 s; finished after 60 s below 400 °C (`obd/DpfRegenDetector.kt`). Thresholds still need confirming with a real regeneration. Demo mode simulates one in minutes 3–6 of every 10. |
| **Gear shifts** | Detected from RPM ÷ speed (`obd/GearShiftDetector.kt`, no gear PID in standard OBD2): the ratio is fixed in each gear, a shift = it leaves one steady level and settles at another. CSV columns `kmh_per_1000` (speed at 1000 rpm; `rpm_per_kmh` in files from before v0.21.1) and `gear_shift` (1 = up, -1 = down, 0 = none). Live tab flashes ▲/▼ SHIFT. Not detected below 10 km/h or at idle rpm (clutch/neutral). |
| **Rides** | List of rides → detail with stats, a GPS route preview coloured by RPM/speed/pedal/load/boost, charts, **CSV export**: **Save to…** (system Save screen → Google Drive, phone storage…) or **Share CSV** (e-mail, apps…), delete. **Analyse on the web** opens the ride viewer website: with Drive backup on, the ride is under "Open from Google Drive" there; otherwise the CSV is saved first and picked on the website. The App tab has the website too, with **Share link** to open it on a computer (`ui/WebsiteUi.kt`). |
| **BMW module scan** | Diagnostics tab: asks 10 main F30/F31 modules (DDE, EGS, ZGW, FEM, KOMBI, DSC, EPS, ACSM, IHKA, head unit) over BMW extended addressing to identify themselves (VIN, part / serial / software number). **Read-only by construction:** `BmwReadOnly` only lets 3E 00 and 22 xx xx through (`obd/BmwModuleScan.kt`). Results go to the diagnostic report. Demo mode simulates 6 modules. |
| **Climbs** | After every ride the app finds climbs (≥ 30 m up, ≥ 500 m, ≥ 3 %) from the phone's barometer (recorded as `phone_alt`; GPS altitude if the phone has none) and stores how each was driven: time, fuel (petrol), entry/exit speed, RPM, pedal, gear, enrichment (`data/ClimbDetector.kt`, `data/ClimbLog.kt`). Repeats of the same hill are grouped. **Rides tab → Climbs** lists them per hill with the least-fuel attempt marked ; tap a hill to **compare** its attempts: dots on fuel-vs-time, fuel-vs-RPM and fuel-vs-pedal charts coloured by gear, and a ranking by fuel corrected for speed in/out and height (`data/HillComparison.kt`; time instead of fuel on cars without fuel data). A ride's page shades its climbs on every chart, the route and an altitude chart. |
| **Cars** | Every ride is saved with the car it was recorded in – nothing to set up or name. The app recognises the car by its VIN (maker from the first 3 characters), diesel or petrol from PID 0x01, and turbo from turbo PIDs or boost above 0.3 bar ("no turbo" only after hard driving without boost). It shows it as e.g. *BMW · diesel · turbo* on rides, in the CSV (`# Car:` line) and on the website. Rides from before were linked by their recorded values. Climbs, hill comparison and the efficiency map show one car at a time (the connected one, else the latest; buttons to switch only with 2+ cars), each with its own weight (`data/CarIdentity.kt`, `data/CarLog.kt`). |
| **Ride end** | A ride ends 4 s after the engine computer stops answering (ignition off), cut at its last answer. Automatic start-stop keeps the ignition on, so the ride goes on; standing with the engine running ends it after the chosen minutes. |
| **Tablet & sideways** | On a tablet (shortest side ≥ 600 dp) the Live tab shows 18 tiles upright; sideways 16 tiles with the RPM × load map always beside them, and the Rides tab shows the ride list and the opened ride side by side. Held sideways (phone or tablet) the tabs move to the left edge; a phone sideways shows 8 tiles (`ui/ScreenSize.kt`). |
| **Efficiency map** | **Rides tab → Efficiency:** RPM × load map coloured by how much of the fuel's energy reaches the wheels (red ≤ 10 %, green ≥ 30 %), over all rides with fuel data and altitude (petrol cars). Wheel power is estimated from physics: climbing (grade from the barometer), accelerating, air resistance (CdA 0.65 m²) and rolling resistance (0.012), with the car + driver weight of that car. Only moments on the pedal count. Tap a cell for its numbers; the five best cells are listed (`data/EfficiencyMap.kt`). |
| **Petrol cars** (e.g. VW Polo 1.2 TSI) | The app reads diesel/petrol (PID 01) and the VIN on connect. Petrol: measured and target lambda, air–fuel ratio, short/long fuel trims, fuel system status (closed loop / enrichment / fuel cut), ignition timing, O2 sensor after the catalyst, and **fuel use** (L/h and L/100 km) calculated from air flow and lambda (`obd/EngineType.kt` → `FuelCalc`). The Live tab puts these first; no DPF warning (a petrol catalyst is always hot). The PID scan is saved per car (VIN), so one adapter can move between cars. Demo mode has a petrol car too. |
| **Diagnostics** | Check engine light status, stored / pending / permanent fault codes with descriptions (common N47 codes built in), freeze frame, clear codes (with confirmation). Raw **terminal** to send ELM327/OBD commands by hand. **Save diagnostic report…** writes one text file (app/phone info, adapter + protocol, PID scan with raw replies, BMW link test, connection events, adapter traffic, crashes) via the system Save screen – e.g. to Google Drive. |

## Ride viewer (desktop)
**Open it here: https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/** ([sample ride](https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/#sample))

`web/` is a static page that shows an exported ride CSV on a map with linked charts: path coloured by any value, hover the map or a chart to see every value at that moment, drag across a chart to zoom (stats, map and the RPM × load heat map follow). The heat map shows the operating point under the cursor and the time spent per cell on hover; a "Drive review" card shows the app's end-of-ride review when the CSV has one. The file is read only in the browser; nothing is uploaded.
- **Found in the ride** (`web/js/climbs.js`): climbs (same rules as the app, from barometer or GPS height) shaded amber on the charts and the map and listed – click one to zoom to it; gear changes as ▲▼ on the RPM chart; DPF regenerations (DPF ≥ 500 °C for 30 s+) shaded red.
- **Keyboard:** ← → step through the ride (Shift = 10 s), Home/End, Esc resets the zoom. **Save selection as CSV** writes the zoomed part as its own ride file.
- **Logbook** (`web/js/logbook.js`): drop or choose several CSVs at once – totals per car (km, hours, L/100 km, climbs, km per DPF regeneration), consumption and average-speed trends, and a sortable table; click a ride to open it. Files are read once for their summary and not kept in memory.
- **Compare** (`web/js/compare.js`): tick two rides in the logbook, or **Compare with…** on a ride. Stats side by side with the difference, both paths on one map, charts lined up by distance driven (the same spot on the road at the same x) or by time.
- **Hill climbs** (`web/js/hills.js`): **Analyse ›** next to a climb, or a hill in the logbook's *Hill climbs* list. Charts over distance from the bottom (height, speed, estimated wheel power, RPM with the power band, pedal, boost vs target), power by RPM, climb rate (m/min), peak power (best 5 s), time in the power band and lugging, turbo lag, heat at the bottom vs the top, fuel. Power uses the same physics as the app's efficiency map with the car + driver weight from the CSV (`# Car + driver weight:` line); change it on the page (kept per car in the browser). The same hill in several rides (start and end within 200 m) is ranked by climb rate in the logbook; **Overlay attempts** times each over the same stretch of road and draws them on the same charts.
- **Saving fuel** (`web/js/eco.js`): on a ride, where the fuel went (speeding up, steady, slowing down, standing), driving habits next to the average of the car's other open rides, consumption at steady speeds and things to try. In the logbook, *Same trip, less fuel* ranks drives with the same start, end and length and says what was different. **Compare all rides** loads the newest 40 from Google Drive together.
- **Estimated fuel** (`web/js/fuel.js`): petrol cars that report neither air flow nor fuel rate (e.g. VW 1.2 TSI) get fuel use calculated from intake pressure, intake temperature, RPM, lambda and the engine size (entered on the ride page, remembered per car). Always marked as estimated.
- **Explain with AI** (`web/js/facts.js`, `web/js/explain.js`): an AI model on the viewer's own PC ([Ollama](https://ollama.com), e.g. `gemma4:12b` on a 12 GB graphics card) explains the ride or the zoomed part and answers questions. The page calculates the facts (full-throttle values by RPM, heating on climbs, timing in cool vs hot air at the same RPM and load); the model only puts them into words. GPS positions and the VIN are not sent. For the online site, add `https://beaverdamdemo.github.io` to the `OLLAMA_ORIGINS` environment variable (comma-separated, keep what is there) and restart Ollama; `http://localhost:8000` works without that.
- **Run locally:** open `web/index.html` in a browser (everything except "Try a sample ride" works from disk), or `python -m http.server -d web` and go to http://localhost:8000.
- **Online:** https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/. `.github/workflows/pages.yml` publishes `web/` to GitHub Pages on every push to `main` that touches it. One-time setup: repo Settings → Pages → Source: **GitHub Actions**. `…/#sample` opens the sample ride directly.
- Plain HTML + JS, no build step. Leaflet (map, OpenStreetMap tiles) and uPlot (charts) load from a CDN. Names and units come from the CSV's `#` legend, so new values in the app show up in the viewer without changes.
- `web/sample-ride.csv` is **synthetic** demo data, not a real drive.

## Google Drive backup
**App → App tab → "Back up rides to Google Drive".** The first time, Google asks which account to use and to allow access. After that every finished ride is uploaded by itself as a CSV to a **DieselScope rides** folder in the user's own Drive (`drive/DriveSync.kt`). Rides that can't be sent (offline, permission expired) wait and go out when the app is next opened, after the next ride, or with **Sync now**. Already-uploaded rides are remembered and tagged in Drive, so nothing is uploaded twice. Scope is `drive.file`: the app and the website only ever see files they created or the user picked, never the rest of the Drive.

**Website → "Open from Google Drive"** (`web/js/drive.js`): sign in with Google, then pick one of the rides listed, or use **Browse Google Drive…** (Google's file picker). Ride files reach the browser straight from Google; nothing passes through any other server. If Google shares `drive.file` access between the Android and the web client of the same Cloud project, the app's rides are listed right away; if not, a ride shows up in the list after it has been picked once.

### One-time Google Cloud setup
Until this is done the switch in the app fails with a Google error and the website hides the Drive button. Everything in **one** Google Cloud project (console.cloud.google.com):
1. **APIs & Services → Library:** enable **Google Drive API** and **Google Picker API**.
2. **OAuth consent screen** (Google Auth Platform): External; app name DieselScope; under **Data access** add the scope `…/auth/drive.file`. Then **Audience → Publish app** ("In production"). `drive.file` is a non-sensitive scope, so no Google review is needed. In "Testing" mode only listed test users can sign in, and their access expires after 7 days.
3. **Clients → Create client → Android:** package `io.github.beaverdamdemo.dieselobd`, SHA-1 of the **release** key `E9:87:99:64:3B:D3:58:91:ED:E1:F8:7E:CE:7E:A8:43:11:34:90:18`. Create a second Android client with the **debug** key `9F:41:EB:1E:55:DD:CF:5B:D0:9A:95:9D:F8:13:3C:3E:A9:FF:3B:27` for builds run from Android Studio. (Check with `gradlew :app:signingReport`.) The app needs no client ID in its code: Google recognises it by package + signature.
4. **Clients → Create client → Web application:** Authorised JavaScript origins `https://beaverdamdemo.github.io` (add `http://localhost:8000` for local testing). Copy the **client ID**.
5. **Credentials → Create credentials → API key:** restrict it to the **Google Picker API**, application restriction "Websites": `https://beaverdamdemo.github.io/*` (and `http://localhost:8000/*`). Copy the key.
6. **Project settings:** copy the **project number**.
7. Put client ID, API key and project number into `web/js/drive-config.js` and push. These values are public by design (every visitor's browser gets them); steps 4 and 5 limit them to this website.

## Updates (GitHub Releases)
- The app checks the GitHub repo set as `updateRepo` in `gradle.properties` **every time it opens**, and from **App tab → Check for updates**.
  It shows "No updates available" or an "Update available" dialog → **Update now** → download → Android installer (one tap).
- Publish a new version: `.\release.ps1 -Version 0.2 -Notes "what changed"` (bumps the version, builds a signed APK, commits, tags, creates the GitHub release with the APK attached).
- Signing key: `%USERPROFILE%\.android\f31obd-release.jks` + `keystore.properties` (both NOT in git). **Back both up** – without them no update can be installed over the existing app.
- An app installed from Android Studio (debug key) must be uninstalled once before installing the release APK.

## How it works
- `obd/ObdTransport` – byte pipe interface. `BluetoothClassicTransport` (SPP, with the channel-1 fallback many clones need) and `DemoTransport` (simulated ELM327 + N47). **BLE = add one more implementation here**, nothing else changes.
- `obd/Elm327` – ELM327 text protocol: init (`ATZ ATE0 ATL0 ATS0 ATH0 ATAT1`, `ATSP6` = CAN 11bit 500k first, auto-search fallback), supported-PID detection, the "response count" speed-up (`010C1`).
- `obd/Pids` – PID definitions. Fast PIDs every cycle, medium every 2nd, slow every 10th. PIDs the car doesn't support are skipped.
- `obd/ObdParser` – pure parsing (single + multi-frame CAN, DTCs). Covered by unit tests.
- `ObdManager` – connection, polling loop, recording, GPS. `data/RideDatabase` – SQLite (rides + samples).

Unit tests: `./gradlew testDebugUnitTest` (16 tests, including a full init → read → DTC → clear run against the demo car).

## Things to check in the real car
- Which PIDs the N47 actually supports: Diagnostics → Terminal → `0100`, `0120`, `0140`. Tiles the car doesn't support show `n/a`.
- Poll rate (shown as Hz in the status bar). The demo gets ~2.5–3 Hz. A real clone may be slower. If it is below ~2 Hz, the medium/slow PID lists in `Pids.kt` can be trimmed.
- Boost = MAP − baro. The N47's MAP PID may report max 255 kPa (≈1.5 bar boost).

## Next stages
1. OpenStreetMap ride view (osmdroid) with the route coloured by any value + tap for details.
2. Live efficiency map (RPM × load) with the "ball" showing the current operating point – 2D first, then 3D.
3. BLE transport (if needed).
4. Optional: BMW-specific fault memory over UDS (adapter dependent).

## Build note (this PC)
Avast's HTTPS scanning replaces certificates, so command-line Gradle with plain Java fails with `PKIX path building failed`.
Android Studio may handle it on its own. If not: Avast → Settings → Protection → Core Shields → Web Shield → turn off **HTTPS scanning**,
or import the Avast root certificate into the Java trust store used by Gradle.
