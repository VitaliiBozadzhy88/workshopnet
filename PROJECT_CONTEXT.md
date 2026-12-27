# WorkshopNet Manager + Wheel Aligner — Full Project Context

## Project Overview

Workshop-Net compatible DMS (Dealer Management System) + Wheel Alignment Station simulator.
Two JavaFX applications sharing a NETMAN server for order/data exchange via XML protocol.

**Root:** `~/Desktop/WorkshopNetManager/`
**Stack:** Java 25, JavaFX 23, Maven, SQLite, AtlantaFX (DMS: NordDark, Aligner: PrimerLight + aligner.css)

---

## Architecture

### 3 Components

| Component | Main Class | Maven Profile | Port |
|---|---|---|---|
| WorkshopNet Manager (DMS) | `com.workshopnet.App` | default | embeds NETMAN on 8181 |
| Wheel Aligner Station | `com.workshopnet.aligner.WheelAlignerApp` | `-Paligner` | polls NETMAN, DLOC ALIGN01 |
| Beissbarth Aligner (Q.Lign 360 / Easy 3D / ML Tech+) | `com.workshopnet.aligner.BeissbarthAlignerApp` | `-Pbeissbarth` | polls NETMAN, DLOC BEISS01 |
| Bosch Aligner (FWA 4430 / FWA 4630) | `com.workshopnet.aligner.BoschAlignerApp` | `-Pbosch` | polls NETMAN, DLOC BOSCH01 |
| NETMAN Server | `com.workshopnet.server.NetworkManager` | embedded in DMS | 8181 |

### Launch Commands

```bash
# Build
JAVA_HOME=~/Library/Java/JavaVirtualMachines/openjdk-25.0.2/Contents/Home mvn clean compile

# Run DMS (includes embedded NETMAN)
mvn -q javafx:run

# Run Wheel Aligner (separate window)
mvn -q javafx:run -Paligner

# Run standalone NETMAN server
mvn -q exec:java -Pnetman
```

### App icons (click to start, macOS)
`Apps/` contains `WorkshopNet Manager.app`, `WorkshopNet Aligner.app`, `Beissbarth Aligner.app`, `Bosch Aligner.app`.
Each app runs `Contents/Resources/launcher.sh`: finds the project (`Apps/..`, fallback `~/Desktop/WorkshopNetManager`),
JDK 25 (`~/Library/Java/JavaVirtualMachines/openjdk-25*`, `/usr/libexec/java_home -v 25`) and `mvn` from the login-shell PATH,
compiles when sources changed (lock against parallel builds) and starts `mvn javafx:run -P<profile>`.
Log: `~/Library/Logs/WorkshopNet/<App>.log`. Errors are shown as a macOS alert.
DMS → Equipment → wheel aligner card → **Open Station** starts the matching station (`StationLauncher`) in its own JVM;
**Send Order** uses position 60 for wheel aligners. Demo bays: Bay 7 Beissbarth Q.Lign 360 (BEISS01), Bay 8 Bosch FWA 4630 (BOSCH01).

### .command Files (Desktop shortcuts)
- `WorkshopNet-Manager.command` — launches DMS
- `Wheel-Aligner.command` — launches Aligner
- `NETMAN-Server.command` — launches standalone NETMAN
- All use `mvn` with proper JAVA_HOME and PATH

---

## NETMAN Protocol

- HTTP POST to `http://localhost:8181/WorkshopOrder.bb`
- XML format: XMLMSG DTD 1.4.0.0 / WorkshopOrder 1.4.1.0
- Key operations: ListOrder, GetOrder, CreateOrder, StartOrder, UpdateOrderStatus, StoreResult, ServiceLogin

### Key Classes
- `WorkshopNetClient` — HTTP client for NETMAN
- `WorkshopNetXmlBuilder` — builds XML requests
- `WorkshopNetXmlParser` — parses XML responses
- `RequestHandler` — server-side request processing
- `DataStore` — SQLite storage (netman_data.db)
- `NetworkManager` — HTTP server
- `ServiceRegistry` — equipment registration

---

## Wheel Aligner (WorkshopNet Aligner, ExpressAlign® style)

### Design reference
`src/main/resources/images/aligner/main_alignment_screen.png` (Hunter WinAlign ExpressAlign look).
All UI elements are real JavaFX controls; the reference picture is used only as the source of the
cropped assets listed below.

### Window layout
```
+--------------------------------------------------------------------------------+
| // WorkshopNet Aligner | Make Model : years : drive               ?  _  []  X  |  title bar (undecorated stage)
+------------+---------------------------------------------------+---------------+
| Vehicle    |                                                   | Home          |
| View       |   Centre screen (one of):                         | Vehicle       |
| English    |   Home (work orders) / Vehicle View / English     | Specs         |
| Measurem.  |   Measurements / Bar Graphs / Cross & Total Toe / | Sensors       |
| Bar Graphs |   Specifications / Sensors                        | Tools         |
| Cross &    |                                                   | Report, Print |
| Total Toe  |                                                   | Settings,Info |
|            |                                                   | Front / Rear  |
+------------+---------------------------------------------------+---------------+
| Press F4 to continue the procedure or select a printout.          (instruction) |
| [ExpressAlign Preferences] [Print Symptom Report] [prn] [Print Analysis] [GREEN]|
+--------------------------------------------------------------------------------+
```
- Centre screens are drawn on a fixed 1311 x 737 design canvas (`FitPane`) that scales uniformly,
  so values and the procedure panel stay exactly where the design puts them at any window size.
- On the Home screen the bottom buttons are: Preferences, Refresh Orders, Demo Vehicle, Begin Alignment.

### Procedure (green button = F4)
| Step | Screen | Green button shows |
|---|---|---|
| Home, order selected | Work orders table | Begin Alignment |
| Rolling compensation (2.4 s) | Vehicle View + progress overlay | Measuring... |
| BEFORE | Vehicle View (before values) | Adjust Rear Camber & Toe |
| ADJUST_REAR (RL/RR camber, toe) | Vehicle View | Adjust Front Camber |
| ADJUST_FRONT_CAMBER (FL/FR camber, caster) | Vehicle View | Adjust Front Toe |
| ADJUST_FRONT_TOE (FL/FR toe) | Vehicle View | Show Vehicle Measurements |
| SHOW_MEASUREMENTS | English Measurements | Check With ExpressAlign® |
| CHECK (re-measure, "after" values) | English Measurements | Print |
| PRINT (report saved + StoreResult to NETMAN) | Report window | Next Vehicle |

- Begin Alignment sends `UpdateOrderStatus` (position 60, Active); Print sends `StoreResult` (OK / NOT_OK).
- Procedure panel items, the front/rear axle toolbar buttons and clicking any value jump to the matching step.
- Keys: ↑/↓ coarse (0.05°), ←/→ fine (0.01°), Tab next angle, F4 continue, F1 help (steps configurable).
- An angle locks (green check icon) when it reaches the lock zone (in spec and within 30 % of the tolerance
  around the preferred value); the next unlocked angle of the step becomes active automatically.
- Polling: ListOrder every 5 s (configurable); positions DID *WA*, position 60, status New/Active/Interrupted.

### Buttons
| Control | Action |
|---|---|
| Title ? / F1 | Help (procedure and keys) |
| Title _ / [] / X | Minimize / maximize-restore (visual bounds) / close (confirms if a job is running) |
| Left cards | Vehicle View, English Measurements, Bar Graphs, Cross & Total Toe |
| Home | Work orders screen (Continue Alignment for the running job) |
| Vehicle (car) | Vehicle/spec selection; with no job it starts a demo job with the chosen vehicle |
| Specs (yellow axle) | Specification screen (min / preferred / max + live values) |
| Sensors (crosshair) | Target status, rolling compensation, calibration check |
| Tools | Center steering, steering angle sensor reset, raise / lower lift, compensation, calibration |
| Report | Vehicle Alignment Report (before / after) |
| Print | Prints the current screen |
| Settings | ExpressAlign® Preferences (steps, auto-lock, NETMAN host/port/DLOC/poll, shop, technician) |
| Info | About |
| Front / Rear axle | Jump to Adjust Front Camber / Adjust Rear Camber & Toe |
| Print Symptom Report | Before values + pull / tire wear symptoms |
| Printer toggle | Choose printer (green = printer available) |
| Print Analysis | Before / after report |
| Report window | Print, Save HTML (~/WorkshopNetAligner/reports, opens in browser), Close |

### Aligner files (`com.workshopnet.aligner`)
- `WheelAlignerApp` — entry point, undecorated stage, key filter, edge resizing
- `AlignerController` — layout (title bar, sidebar, toolbar, bottom bar), procedure state machine, dialogs, NETMAN
- `ProcedureStep` — ExpressAlign steps, green-button labels, adjustment targets
- `AlignmentSession` — order, spec, 4 sensors, before/after snapshots, derived values (thrust, total toe, cross camber/caster, setback)
- `WheelSensor` — per-wheel angles (index 0 camber, 1 caster, 2 toe), spec, lock zone
- `VehicleSpec` — manufacturer specs (Jeep Compass, VW Golf, Opel Astra, Renault Megane, MB A/C-Klasse, BMW 7, Ford Galaxy), model matching
- `AlignOrder`, `AlignerPrefs` (java.util.prefs), `Assets`, `FitPane`, `ValueBox`, `AlignerView`
- Screens: `HomeView`, `VehicleView`, `MeasurementsView`, `BarGraphView`, `CrossToeView`, `SpecsView`, `SensorsView`
- `ReportFactory` — Symptom Report / Vehicle Alignment Report as JavaFX node and HTML
- `src/main/resources/css/aligner.css` — theme (colours sampled from the design)

### Image assets (`src/main/resources/images/aligner/`)
- `center_vehicle.png` — vehicle picture for the Vehicle View (design centre area, live values added by the UI)
- `thumb_vehicle_view.png`, `thumb_measurements.png`, `thumb_bar_graphs.png`, `thumb_cross_toe.png` — sidebar cards
- `tb_home/vehicle/specs/target/tools/report/print/settings/info.png`, `tb_axle_front.png`, `tb_axle_rear.png` — toolbar
- `title_help/min/max/close.png`, `logo_stripes.png`, `icon_edit.png`, `check_ok.png` — title bar and value icons
- `car_chassis_topdown.png`, `tire_wear_inner/outer/center.png` — measurements, cross toe, symptom report
- `main_alignment_screen.png` — design reference

### Module info
`module-info.java` requires `java.prefs` (aligner preferences) in addition to JavaFX, AtlantaFX, SQL, HTTP, XML, jdk.httpserver.

### Demo Data (7 orders in NETMAN)
| Order | Vehicle | Plate | Owner | Has Alignment (pos 60) |
|---|---|---|---|---|
| 20210101 | VW Golf | AA BB 1111 | Johann Maier | YES |
| 20210102 | Opel Astra | BB AG 8765 | Friedrich Ackermann | No |
| 20210103 | Renault Megane | TU RZ 4532 | Ingeborg Redlich | No |
| 20210104 | MB A Klasse | S HZ 876 | Computer Service Auer | YES |
| 20210105 | BMW 7 | M X 999 | Xaver Rubenbaur | No |
| 20210106 | Ford Galaxy | ES AX 5345 | Erika Mustermann | No |
| 20220308 | Mercedes-Benz | TE ST 1234 | Max Mustermann | No (has Toe In/Out) |

## Brand stations

Shared core: `StationCore` (NETMAN polling, order queue, UpdateOrderStatus Active, StoreResult, report saving/printing),
`AlignmentSession` (incl. vehicle dimensions: wheelbase L/R, track F/R), `VehicleSpec`, `WheelSensor`, `ReportFactory` (station name in header).
Each station keeps its own preferences (`java.util.prefs` node `com/workshopnet/aligner/bosch` / `.../beissbarth`), including the equipment model.

### Bosch Aligner — `BoschStation`, `BoschValueBlock`, `css/bosch.css`
- Models: Bosch FWA 4630 (3D, rolling run-out compensation), Bosch FWA 4430 (CCD, raised per-wheel compensation 3 × 90°, needs F7).
- Programs (tab bar): Preparation (customer & vehicle, inspection list), Standard measurement (run-out compensation, caster swing,
  initial measurement, rear axle, front axle, final measurement, measurement record), Quick measurement (run-out, diagnosis, setting, record),
  Random measurement (general view, rear, front, record), Maintenance (version record / unit status, sensor configuration, system settings).
- Function keys: F1 Reset measurement, F2 Back, F3 Forwards, F4 Exit, F5 Online help, F6 Print, F7 Measurement raised,
  F8 Specified values, F9 General view, F10 Additional measurement quantities (SAI, included angle, setback, wheelbase, track).
- Value block: white background + green text = within tolerance, red background + black text = outside; arrow on the scale shows the
  value against the tolerance; wrench (double-click) = setting help. Setting: ↑↓ coarse, ←→ fine, Tab next block, click = select.
- Measurement record: report shown, saved as HTML and StoreResult sent to NETMAN automatically; F3 = new vehicle.

### Beissbarth Aligner — `BeissbarthStation`, `ArcGauge`, `css/beissbarth.css`
- Models: Q.Lign 360 (Q.Grip targets, instant results, no run-out compensation), Easy 3D (rolling run-out compensation),
  ML Tech+ (auto-tracking camera beam, direction/progress shown during compensation and caster sweep).
- Workflow (left stepper, Back / Next buttons, F2 / F3): Job → Vehicle → Targets/Compensation → Caster sweep → Measurement → Adjustment → Report.
  SmartTest (quick check): Job → Vehicle → Targets → Result → Printout.
- Measurement: arc gauges per wheel, axle values, vehicle dimensions with structure check (wheelbase difference ≤ 5 mm).
- Adjustment: rear / front axle tabs, live gauges, OEM adjustment help.
- Report themes: Standard protocol, Customer printout (symptoms), Accident report (vehicle dimensions); Print, Save HTML, Finish & send (StoreResult).
- Stream-to-X: built-in web page (default port 8282) with live values for any browser in the workshop network.

### Hunter WinAlign Reference (from PDFs studied)
- HawkEye HS221/HS223 sensors, 10M pixel cameras
- Measurements: SAI, Included Angle, Set Back, Max Steering Angle, Wheelbase/Track Width Difference, Lateral Offset, Rear Set Back, Axle Offset
- Rolling compensation: Back/Forward or Forward-only
- Printout format: Before Measurements + Current Measurements, green bars = in spec, red = out
- WinAlign Lite: optimized for speed, QuickGrip adapters, QuickComp
- CodeLink: OBD-II steering angle reset integration

## Diagnostic units (v2.0.0) — `com.workshopnet.diag`, DId family AWNTXDG (AWNTXDG000)

| Station | DLoc / bay | App class | Maven profile | macOS app | CSS |
|---|---|---|---|---|---|
| Bosch KTS 590 + ESI[tronic] 2.0 | DIAG01 / Bay 4 | `KtsApp` → `EsiView` | `-Pkts` | Bosch KTS.app | `esi.css` |
| Hella Gutmann mega macs X | DIAG02 / Bay 23 | `MegaMacsApp` → `MegaMacsView` | `-Pmegamacs` | Hella mega macs X.app | `mmx.css` |
| Beissbarth ICperform Diagnosis | DIAG03 / Bay 24 | `BeissbarthDiagApp` → `BeissbarthDiagView` | `-Pbdiag` | Beissbarth Diagnosis.app | `bdiag.css` |

- `DiagCatalog`: 12 control units (address, protocol, group), fault codes with likely causes (%), repair steps, related actual values; actuators; service functions with preconditions and steps; OBD readiness monitors (petrol / diesel).
- `DiagCore`: order → VCI connect (battery voltage, OBD socket position, VIN read vs. order) → gateway login (Cyber Security Management, model year ≥ 2020) → global scan → per unit: identification, fault memory + freeze frame, actual values (graph), actuator tests (OK / NOT OK), adjustments / special functions / service reset, coding → clear → control scan (active faults return unless "Repair carried out" or the fixing function ran) → protocol (StoreResult). Fault pattern seeded per order/position.
- `DiagScreen`: shared panels; `ParamGraph`: recorder graph of up to 4 values.
- Report rows: Vehicle / connection (VIN, battery, mileage, gateway, units, fault counts, scans), one row per fault code (first scan → final scan), actuator tests, functions, repairs, OBD (readiness, MIL, OBFCM), actual values engine (first scan → final).
- Keys: Enter / F12 continue · F6 scan · F7 clear · F8 report · F5 orders · Esc cancel (ESI also F3 back).

## A/C service units (v2.1.0) — `com.workshopnet.ac`, DId family AWNTXAC (AWNTXAC000)

| Station | DLoc / bay | App class | Maven profile | macOS app | CSS |
|---|---|---|---|---|---|
| Bosch ACS 863 (R1234yf) | AC01 / Bay 25 | `AcsApp` → `AcsView` | `-Pacs` | Bosch ACS.app | `acs.css` |
| Beissbarth ACSafe 10 (R1234yf) | AC02 / Bay 26 | `AcSafeApp` → `AcSafeView` | `-Pacsafe` | Beissbarth ACSafe.app | `bac.css` |
| Dometic WAECO ASC 5500 G RPA (R1234yf) | AC03 / Bay 27 | `AscApp` → `AscView` | `-Pasc` | Waeco ASC.app | `asc.css` |

- `AcCore`: refrigerant identification (purity ≥ 95 %) → recovery 30 kg/h → pressure rise → used oil → vacuum → vacuum hold test → fresh oil (PAG / POE for hybrids) → UV → charge ±10 g → hose clearing → performance test. Machine time runs 40× faster. Seeded vehicle condition per order (salt "A/C11:"): 20210101 leak at the condenser, 20210104 condenser fan, 20210106 tight. Decisions: leak (search, repair → repeat vacuum + leak test, carry on, stop), bad refrigerant (stop), performance NOT OK (repair → repeat, accept), low vessel (fill).
- Machine stock and counters are kept in the preferences: vessel, PAG, POE, UV, used oil, vacuum pump oil hours (60 h), dryer filter kg (150 kg).
- `AcScreen`: shared panels; `Manometer`: LP / HP gauges.
- Waeco user codes: 1111 Max Mustermann, 2222 Lena Vogt, 3333 Ayse Demir, 4444 Jan Kowalski, 5555 Ivan Petrenko.

## ATF service (v2.2.0) — `com.workshopnet.atf`, DId family AWNTXTF (AWNTXTF000)

| Station | DLoc / bay | App class | Maven profile | macOS app | CSS |
|---|---|---|---|---|---|
| Generic Workshop-Net ATF Unit | ATF01 / Bay 28 | `AtfApp` → `AtfView` | `-Patf` | Workshop-Net ATF.app | `atf.css` |

- `AtfCore`: database of 10 transmissions (fluid, capacity, sump, level-check window, adapters, connection point) → connection (cooler lines / dipstick tube / fill-check plug, automatic flow direction) → warm-up ≥ 40 °C → cleaner 300 ml / 15 min with selector prompts P-R-N-D → pan / filter (drain, confirm, refill) → dynamic exchange (factor 1.0–3.0 × capacity, 2.2 l/min, balance limit 0.15 l, pressure limit 5 bar, condition index) → level check in the temperature window with ADD / REMOVE (±0.10 l) → hose cleaning 0.3 l. Machine time 30× faster.
- Unit stock in preferences: fresh canister (25 l) with fluid type, used tank (25 l), cleaner bottles; checks before start: wrong fluid → change + zero cross contamination, fresh too low, used tank full.
- Demo positions (fresh DB): 20210105 BMW 7 (ZF 6HP26, tight), 20210101 Golf (Aisin 09G, adapter leak), 20210103 Mégane (DP0/AL4, clogged filter → pressure alarm if pan step deselected).
