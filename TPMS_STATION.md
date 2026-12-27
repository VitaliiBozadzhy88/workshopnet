# TPMS station (v2.5.0)

Workshop-Net DId **AWNTXTP000** (family AWNTXTP, position 200 "Tyre Pressure").
Package `com.workshopnet.tpms` — `TpmsCore` (vehicle DB, sensors, OBD, programming, relearn, pressure, protocol), `TpmsView`, `TpmsApp`.

| App | DLoc | Bay | Maven profile | Main class |
|---|---|---|---|---|
| Workshop-Net TPMS.app | TPMS01 | Bay 32 | `tpms` | `tpms.TpmsApp` |

## Workflow (guided "next step" button)
1. **Vehicle & system** — VIN / make-model-year → on-tool DB: direct / indirect / none, RF 433.92 MHz, OE sensor, valve + torque, ECU, relearn procedure, OBD location, placard pressures (editable), unit bar/psi/kPa.
2. **Check sensors** — LF 125 kHz trigger FL → FR → RR → RL; telegram: ID, pressure, temperature, battery, mode (Park / Learn / Drive), frequency. 3 attempts → NO_RESPONSE (retry / mark defective).
3. **OBD / ECU** — VCI connect, ECU sensor IDs vs activated IDs (match / other position / unknown), DTCs, warning lamp, clear DTCs. ID_MISMATCH → relearn.
4. **Program sensor** — universal sensor: copy by activation, copy by OBD, manual ID, auto create (new ID → relearn). INSTALL (valve nut 4.0 Nm, core 0.4 Nm). Low-battery sensors (< 20 %) are replaced by copy by activation.
5. **Relearn** — OBD (write 4 IDs), stationary (LEARN_MODE, trigger each wheel, horn), automatic (drive > 25 km/h, 10 min).
6. **Tyre pressure** — per wheel gauge, ±0.1 bar, set to placard (cold). Indirect: store pressures (initialise) + calibration drive (12 min).
7. **Final check** — trigger all 4 again, DTCs, warning lamp → Result → Send to DMS.

## Screens
Header · prompt · navigation (Orders, Vehicle & system, Check sensors, OBD / ECU, Program sensor, Relearn, Tyre pressure, Final check, Result, Log, Tool settings) · handheld tool on the right (screen with mini car + last telegram, progress, LED, TEST key) · wheel board (car top view + 4 wheel cards) used for check / pressure / final.

## Protocol
TPMS system rows (type, frequency, OE sensor, relearn, lamp, DTCs, placard) + per wheel (pressure before/after with placard ±0.1, sensor ID vs ECU, battery, temperature, OE / replaced) + result. 8 (no TPMS) / 13 (indirect) / 30 (direct) values, all fields filled.

## Demo data (seed salt `TP153:`)
| Order | Vehicle | Scenario |
|---|---|---|
| 20210105 | BMW 745i E65 (2003, RDC) | RL sensor dead → copy by OBD; FL/FR/RR battery 16–19 % → copy by activation; no relearn |
| 20220308 | E 220 d 4MATIC (2019) | new wheel set → IDs unknown (C0775) → automatic relearn drive |
| 20210106 | Ford Galaxy (2011) | indirect, FL 1.46 bar → set pressures, store, calibration drive |
| 20210101 | Golf IV (1998) | no TPMS → pressures only |
| without order | C 200 W206 (2022) | stationary relearn demo |
