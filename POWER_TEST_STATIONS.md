# Power test stations (v2.3.0)

Workshop-Net DId **AWNTXPT000** (family AWNTXPT, position 180 "Power Test").
Package `com.workshopnet.dyno` — shared core `DynoCore`, shared UI blocks `DynoScreen`, `Dial`, `PowerChart`.

| App | DLoc | Bay | Maven profile | Main class | Dyno |
|---|---|---|---|---|---|
| MAHA LPS 3000.app | DYNO01 | Bay 29 | `lps` | `dyno.LpsApp` | MSR 500/1, single axle (2WD) |
| Workshop-Net Dyno.app | DYNO02 | Bay 30 | `wndyno` | `dyno.WnDynoApp` | 4WD, front + rear axle |

## Workflow (both apps)
1. **Order** — jobs with AWNTXPT000 from NETMAN (claim on start, TAKEN by other station is locked).
2. **Vehicle data** — make/variant/VIN from dossier; nominal kW / rpm (editable), drive, gearbox, measuring gear (ratio ≈ 1:1, default 4.), RPM source (OBD / optical / trigger clamp / calculated).
3. **Test programme** — Engine power (continuous or discrete), Engine flexibility 60–100 km/h, Speedometer check (50/80/100 km/h, ECE R39). Acceleration rate, correction standard (DIN 70020, EEC 80/1269, ISO 1585, SAE J1349, JIS D1001) with live correction factors from the interface box (temperature, pressure, humidity).
4. **Preparation** — lifting beam down, straps, cooling fan, exhaust extraction, tyre pressure, danger zone clear.
5. **Run** — oil < 80 °C → warm-up with load simulation (constant speed 80 km/h). Power: approach in measuring gear → full throttle → acceleration to max rpm → declutch → coast-down with controlled deceleration (drag power). Engine power = wheel + drag power × correction factor.
6. **Result** — curves (engine corrected, wheel, drag, torque), table, verdict (±10 % of nominal), diagnosis; Send to DMS (StoreResult, 27 values, all 8 fields).

## Decisions (operator messages)
- **AWD** on 2WD dyno (LPS only): activate dyno mode with tester / disconnect prop shaft.
- **OIL_COLD**: warm up with load simulation.
- **THROTTLE**: full throttle released during the run → repeat.
- **SLIP**: tyre slip (roller ≠ wheel speed) → raise tyre pressure / tighten straps → repeat or skip.
- **SPEEDO_ENTRY**: enter indicated speed (or take the OBD value).

## LPS 3000 screens
Title bar · status line (dyno status, v, F, P, ambient, prompt) · tree menu (Measurements: Load Simulation — Constant Traction / Speed / Engine RPM / Standstill; Measure Engine Power — Display Last / Continuous / Discrete; Engine Flexibility Test; Speedometer Check · Settings: Vehicle Data, RPM Setting, Units / Power Correction, Device / Interfaces · Diagnosis / Service: Dyno Status, Database) · four circular dials (wheel power, engine speed, roller speed, tractive force) + curve · F-key bar F1 Help, F2 Lift, F3 Fan, F5 Print, F6 Correction, F8 Assist, F9 Stop, F10 Next.

## Generic dyno screens
Tabs Orders / Vehicle / Setup / Run / Results / Speedometer / Log · big tiles (power, wheel, torque, rpm, speed, gear) · live curve · front/rear axle roller view with power split · STOP + driver assist + primary action.

## Demo data
Power test positions on 20210101, 20210102, 20210104, 20210106, 20220308. Seed salt `PT8:` gives: 20210101 Golf — power −16 % (intake restricted / misfire), 20210104 A 160 — tyre slip, 20220308 E 220 d 4MATIC — AWD decision on LPS. E 220 d master data is now 4MATIC.

## Related fix in v2.3.0 — offline station shown "Busy"
- `LiveData.stationStatus`: Offline has priority over Busy.
- `NetworkManager.checkHeartbeats`: positions held by a station without heartbeat for 15 min (`STALE_HOLD_MS`) are returned to the queue (status New, event RELEASED).
- Equipment card: warning + **Release** button for positions held by an offline station.
