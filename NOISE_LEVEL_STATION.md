# Noise level station (v2.4.0)

Workshop-Net DId **AWNTXNL000** (family AWNTXNL, position 220 "Noise Level").
Package `com.workshopnet.noise` — `NoiseCore` (method, physics, protocol), `NoiseView` (screens), `NoiseApp`.

| App | DLoc | Bay | Maven profile | Main class |
|---|---|---|---|---|
| Workshop-Net Noise Meter.app | NOISE01 | Bay 31 | `noise` | `noise.NoiseApp` |

## Method (stationary near-field test, ISO 5130 / UN R51 Annex 3 style)
1. **Reference** — U.1 stationary noise dB(A) and U.2 engine speed from the registration certificate; without U.2 the target speed is calculated from rated speed S: ¾ S (S ≤ 5000), 3750 rpm (5000 < S < 7500), ½ S (S ≥ 7500).
2. **Instrument** — class 1 sound level meter (IEC 61672-1), A-weighting, time weighting F, max hold, range 30–130 dB.
3. **Calibration** — 94.0 dB / 1 kHz before and after the series; ±0.5 dB before (else CAL_DRIFT → adjust sensitivity), drift ≤ 0.5 dB after (else series invalid).
4. **Background** — 10 s, engine off, same mic position, max LAF; must be ≥ 10 dB below U.1 (else BACKGROUND → switch off source and repeat, or continue as indicative). Correction 0.5 … 0.0 dB for 10 … 15 dB difference.
5. **Microphone** — 0.5 m from the outlet, 45° to the flow axis, at outlet height (≥ 0.2 m), wind screen, no reflecting objects within 3 m.
6. **Reading** — idle → target speed ±5 % → hold ≥ 1 s → release throttle rapidly; LAFmax during hold + deceleration. RPM_OUT if the band is left or released too early.
7. **Readings** — 3 valid per outlet, spread ≤ 2 dB (else SPREAD → additional reading, last three count); result = highest reading − background correction, rounded.
8. **Two outlets** — each outlet measured (MIC_MOVE), highest outlet counts.
9. **Horn (optional, UN R28)** — mic 7 m in front, 93 … 112 dB(A) (HORN_POS).
10. **Verdict** — result ≤ U.1 + 5 dB(A), horn OK, calibration valid.

## Screens
Header · prompt bar · step navigation (Orders, Vehicle & U.1, Set-up & calibration, Measurement, Spectrum, Horn, Result, Log, Instrument) · docked sound level meter (LCD: LAF, MAX, LIM, CAL, BGN, bargraph 30–130 with limit marker; engine speed with ±5 % band; stage and hold timer) · action bar (STOP, engine-speed assist, keys, primary action).
- Set-up: calibration card, background card with correction table, checklist, microphone position diagram (top view, 0.5 m / 45°, 3 m zone).
- Measurement: 20 s level / engine-speed history with limit, background, target band, MAX marker; engine control; readings table with spread.
- Spectrum: live A-weighted 1/3-octave 25 Hz … 10 kHz, firing frequency marker, diagnosis guide (boom 63–250 Hz = silencer, hiss 2–6 kHz = leak, 80–400 Hz = sport exhaust).
- Result: verdict, result sheet, readings, bar chart vs U.1 and limit, Send to DMS.

Keys: ↑/↓ throttle · Space release · H horn (hold) · E engine · Enter next · Esc stop.

## Protocol (StoreResult)
Groups: Vehicle / set-up, Instrument, Ambient, Exhaust outlet (1/2), Result, Horn (UN R28) — 28 values (1 outlet) / 33 values (2 outlets), all 8 fields filled.

## Demo data (seed salt `NL44:`)
| Order | Vehicle | Scenario |
|---|---|---|
| 20210101 | VW Golf IV 1.6 | exhaust leak (+10 dB, 2–6 kHz) + rattle → SPREAD → NOT OK |
| 20210106 | Ford Galaxy TDCi | compressor during background → BACKGROUND → repeat → OK |
| 20210105 | BMW 745i | 2 outlets → MIC_MOVE → OK |
| 20220308 | E 220 d 4MATIC | calibration drift → CAL_DRIFT; weak horn 90 dB(A) → NOT OK |
| 20210104 | A 160 | clean → OK (harness shows RPM_OUT with manual throttle) |
