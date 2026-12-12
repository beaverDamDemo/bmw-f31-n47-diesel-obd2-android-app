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
| **DPF regeneration** | Warning on the Live tab (and in the connection notification) while a regeneration is most likely running: catalyst temperature (PID 0x3C – the N47 doesn't report the DPF temperature) above 500 °C for 30 s; finished after 60 s below 400 °C (`obd/DpfRegenDetector.kt`). Thresholds still need confirming with a real regeneration. Demo mode simulates one in minutes 3–6 of every 10. |
| **Gear shifts** | Detected from RPM ÷ speed (`obd/GearShiftDetector.kt`, no gear PID in standard OBD2): the ratio is fixed in each gear, a shift = it leaves one steady level and settles at another. CSV columns `rpm_per_kmh` and `gear_shift` (1 = up, -1 = down, 0 = none). Live tab flashes ▲/▼ SHIFT. Not detected below 10 km/h or at idle rpm (clutch/neutral). |
| **Rides** | List of rides → detail with stats, a GPS route preview coloured by RPM/speed/pedal/load/boost, charts, **CSV export**: **Save to…** (system Save screen → Google Drive, phone storage…) or **Share CSV** (e-mail, apps…), delete. |
| **BMW module scan** | Diagnostics tab: asks 10 main F30/F31 modules (DDE, EGS, ZGW, FEM, KOMBI, DSC, EPS, ACSM, IHKA, head unit) over BMW extended addressing to identify themselves (VIN, part / serial / software number). **Read-only by construction:** `BmwReadOnly` only lets 3E 00 and 22 xx xx through (`obd/BmwModuleScan.kt`). Results go to the diagnostic report. Demo mode simulates 6 modules. |
| **Diagnostics** | Check engine light status, stored / pending / permanent fault codes with descriptions (common N47 codes built in), freeze frame, clear codes (with confirmation). Raw **terminal** to send ELM327/OBD commands by hand. **Save diagnostic report…** writes one text file (app/phone info, adapter + protocol, PID scan with raw replies, BMW link test, connection events, adapter traffic, crashes) via the system Save screen – e.g. to Google Drive. |

## Ride viewer (desktop)
**Open it here: https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/** ([sample ride](https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/#sample))

`web/` is a static page that shows an exported ride CSV on a map with linked charts: path coloured by any value, hover the map or a chart to see every value at that moment, drag across a chart to zoom (stats, map and the RPM × load heat map follow). The heat map shows the operating point under the cursor and the time spent per cell on hover; a "Drive review" card shows the app's end-of-ride review when the CSV has one. The file is read only in the browser; nothing is uploaded.
- **Run locally:** open `web/index.html` in a browser (everything except "Try a sample ride" works from disk), or `python -m http.server -d web` and go to http://localhost:8000.
- **Online:** https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/. `.github/workflows/pages.yml` publishes `web/` to GitHub Pages on every push to `main` that touches it. One-time setup: repo Settings → Pages → Source: **GitHub Actions**. `…/#sample` opens the sample ride directly.
- Plain HTML + JS, no build step. Leaflet (map, OpenStreetMap tiles) and uPlot (charts) load from a CDN. Names and units come from the CSV's `#` legend, so new values in the app show up in the viewer without changes.
- `web/sample-ride.csv` is **synthetic** demo data, not a real drive.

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
