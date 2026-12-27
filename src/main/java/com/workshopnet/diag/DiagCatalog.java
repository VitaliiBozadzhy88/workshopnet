package com.workshopnet.diag;

import java.util.List;

/**
 * Diagnostic content shared by all testers: control units (address, protocol, group), fault codes with
 * text, likely causes and repair steps, actual values, actuators and service functions.
 * The content is generic (multi-brand) and is filtered per vehicle by fuel / equipment.
 */
public final class DiagCatalog {

    private DiagCatalog() { }

    public enum Group { ENGINE("Engine / drive"), CHASSIS("Chassis"), BODY("Body / comfort"), SAFETY("Safety"), INFO("Information / network");
        public final String label;
        Group(String l) { label = l; } }

    /** Actual value definition: id, name, unit, base, amplitude, decimals, lower / upper plausibility limit. */
    public record Param(String id, String name, String unit, double base, double amp, int dec, double min, double max) {}

    /** Actuator: name, description, duration [s], what the technician should observe. */
    public record Actuator(String name, String description, double seconds, String observe) {}

    /** Service function (adjustment / special function) with guided steps and preconditions. */
    public record Service(String name, String category, List<String> preconditions, List<String> steps, double seconds) {}

    /** Fault code template: code, text, likely causes (ranked, %), repair steps, component, parameter ids to check. */
    public record Dtc(String code, String text, List<String> causes, List<String> repair, String component, List<String> params) {}

    /** Control unit template. */
    public record Ecu(String id, String name, String address, Group group, String protocol, String fuel, List<Param> params,
                      List<Actuator> actuators, List<Service> services, List<Dtc> dtcs) {}

    private static Param p(String id, String n, String u, double base, double amp, int dec, double min, double max) {
        return new Param(id, n, u, base, amp, dec, min, max);
    }

    private static Actuator a(String n, String d, double s, String o) { return new Actuator(n, d, s, o); }

    private static Service s(String n, String cat, List<String> pre, List<String> steps, double sec) { return new Service(n, cat, pre, steps, sec); }

    private static Dtc d(String code, String text, List<String> causes, List<String> repair, String comp, List<String> params) {
        return new Dtc(code, text, causes, repair, comp, params);
    }

    public static final List<Ecu> ECUS = List.of(
            new Ecu("ENG", "Engine control unit", "01", Group.ENGINE, "UDS / CAN 500 kbit/s", "*",
                    List.of(p("rpm", "Engine speed", "rpm", 780, 25, 0, 650, 900),
                            p("ect", "Coolant temperature", "°C", 90, 1.5, 0, 80, 105),
                            p("iat", "Intake air temperature", "°C", 28, 1, 0, -20, 60),
                            p("maf", "Air mass", "kg/h", 14.5, 1.2, 1, 8, 25),
                            p("map", "Intake manifold pressure", "hPa", 340, 15, 0, 250, 450),
                            p("load", "Engine load", "%", 21, 2, 0, 12, 35),
                            p("lam", "Lambda probe 1 (upstream)", "λ", 1.0, 0.02, 3, 0.97, 1.03),
                            p("stft", "Short term fuel trim", "%", 0.5, 2.5, 1, -10, 10),
                            p("ltft", "Long term fuel trim", "%", 1.2, 0.3, 1, -10, 10),
                            p("inj", "Injection time", "ms", 2.6, 0.08, 2, 1.8, 4.0),
                            p("ign", "Ignition timing", "° BTDC", 8, 1.5, 1, 0, 20),
                            p("thr", "Throttle valve angle", "%", 3.2, 0.2, 1, 1.5, 6.0),
                            p("fp", "Fuel rail pressure", "bar", 52, 2, 0, 40, 200),
                            p("ubat", "Supply voltage terminal 30", "V", 14.1, 0.08, 2, 13.2, 14.8)),
                    List.of(a("Radiator fan stage 1", "Fan runs at low speed", 10, "Fan audible / turning"),
                            a("Radiator fan stage 2", "Fan runs at high speed", 10, "Fan clearly louder"),
                            a("Fuel pump relay", "Pump runs without the engine", 5, "Pump audible at the tank"),
                            a("EGR valve", "Valve opens 0 → 100 → 0 %", 8, "Position follows the target"),
                            a("Purge valve (canister)", "Valve clicks at 1 Hz", 6, "Clicking audible"),
                            a("Injector cylinder 1–4", "Single injectors are pulsed", 8, "Clicking at each injector"),
                            a("Variable camshaft timing solenoid", "Solenoid pulsed", 6, "Clicking audible")),
                    List.of(s("Throttle body adaptation", "Adjustments / settings",
                                    List.of("Ignition ON, engine OFF", "Coolant temperature > 80 °C", "Accelerator pedal not pressed"),
                                    List.of("Delete adaptation values", "Learn lower mechanical stop", "Learn emergency air position", "Learn upper stop", "Store values"), 12),
                            s("Injector coding (IMA / IQA)", "Special functions",
                                    List.of("Ignition ON, engine OFF", "Codes from the new injectors available"),
                                    List.of("Read current codes", "Enter code cylinder 1", "Enter code cylinder 2", "Enter code cylinder 3", "Enter code cylinder 4", "Write codes"), 10),
                            s("DPF forced regeneration", "Special functions",
                                    List.of("Engine at operating temperature", "Fuel level > 1/4", "Vehicle outside / extraction connected", "Soot load < 45 g"),
                                    List.of("Request regeneration", "Increase idle speed to 1 500 rpm", "Post-injection active, exhaust temp. 600 °C", "Burn-off soot", "Regeneration completed"), 25),
                            s("Reset adaptation values", "Adjustments / settings",
                                    List.of("Ignition ON, engine OFF"), List.of("Delete fuel trim adaptations", "Delete knock adaptations", "Store"), 6)),
                    List.of(d("P0171", "System too lean (bank 1)",
                                    List.of("Air leak after the air mass meter (55 %)", "Air mass meter dirty / faulty (25 %)", "Fuel pressure too low (12 %)", "Injector restricted (8 %)"),
                                    List.of("Check intake hoses and PCV valve for leaks (smoke test)", "Compare air mass at idle with nominal 2.5–4 g/s", "Check fuel pressure", "Clear the code, test drive, re-read"),
                                    "Intake system", List.of("ltft", "stft", "maf", "lam")),
                            d("P0300", "Random / multiple cylinder misfire detected",
                                    List.of("Spark plugs worn (40 %)", "Ignition coil faulty (35 %)", "Injector faulty (15 %)", "Compression loss (10 %)"),
                                    List.of("Read misfire counters per cylinder", "Swap ignition coils between cylinders and re-check", "Check spark plugs", "Compression test"),
                                    "Ignition system", List.of("rpm", "ign", "load")),
                            d("P0420", "Catalyst system efficiency below threshold (bank 1)",
                                    List.of("Catalytic converter aged (60 %)", "Downstream lambda probe faulty (25 %)", "Exhaust leak before the probe (15 %)"),
                                    List.of("Compare upstream / downstream lambda signals", "Check exhaust for leaks", "Emission test (AU)"),
                                    "Catalytic converter", List.of("lam")),
                            d("P0101", "Mass air flow sensor range / performance",
                                    List.of("Sensor contaminated (50 %)", "Air leak (30 %)", "Wiring / connector (20 %)"),
                                    List.of("Compare air mass with load and rpm", "Check connector and wiring", "Replace air mass meter"),
                                    "Air mass meter", List.of("maf", "load")),
                            d("P0128", "Coolant thermostat (coolant temperature below regulating temperature)",
                                    List.of("Thermostat stuck open (80 %)", "Coolant temperature sensor (20 %)"),
                                    List.of("Observe warm-up curve of the coolant temperature", "Replace thermostat"),
                                    "Thermostat", List.of("ect")),
                            d("P2002", "Diesel particulate filter efficiency below threshold",
                                    List.of("DPF damaged (45 %)", "Differential pressure sensor (35 %)", "Pressure hoses (20 %)"),
                                    List.of("Check differential pressure hoses", "Read soot load and ash", "Forced regeneration"),
                                    "Particulate filter", List.of("load")),
                            d("P0087", "Fuel rail / system pressure too low",
                                    List.of("Fuel filter clogged (40 %)", "Low pressure pump (30 %)", "High pressure pump (20 %)", "Pressure sensor (10 %)"),
                                    List.of("Check low pressure", "Replace fuel filter", "Check rail pressure under load"),
                                    "Fuel system", List.of("fp")))),
            new Ecu("TCU", "Transmission control unit", "02", Group.ENGINE, "UDS / CAN 500 kbit/s", "AUTO",
                    List.of(p("gear", "Engaged gear", "", 0, 0, 0, 0, 0), p("atf", "Transmission oil temperature", "°C", 72, 1, 0, -20, 120),
                            p("tcc", "Torque converter slip", "rpm", 35, 8, 0, 0, 150)),
                    List.of(a("Shift solenoid valves", "Valves activated one after the other", 8, "Clicking audible")),
                    List.of(s("Adaptation values reset / relearn", "Adjustments / settings", List.of("Oil temperature 30–50 °C", "Engine running, P selected"),
                            List.of("Reset adaptation values", "Engage R / D 3 × each", "Store"), 10)),
                    List.of(d("P0730", "Incorrect gear ratio", List.of("Clutch pack worn (45 %)", "Oil level / quality (35 %)", "Solenoid valve (20 %)"),
                            List.of("Check ATF level and condition", "Read adaptation values", "Road test"), "Transmission", List.of("tcc", "atf")))),
            new Ecu("ABS", "ABS / ESP", "03", Group.CHASSIS, "UDS / CAN 500 kbit/s", "*",
                    List.of(p("vfl", "Wheel speed front left", "km/h", 0, 0, 1, 0, 0), p("vfr", "Wheel speed front right", "km/h", 0, 0, 1, 0, 0),
                            p("vrl", "Wheel speed rear left", "km/h", 0, 0, 1, 0, 0), p("vrr", "Wheel speed rear right", "km/h", 0, 0, 1, 0, 0),
                            p("bp", "Brake pressure", "bar", 0, 0.2, 1, 0, 2), p("yaw", "Yaw rate", "°/s", 0, 0.1, 2, -0.5, 0.5),
                            p("lat", "Lateral acceleration", "m/s²", 0, 0.03, 2, -0.2, 0.2)),
                    List.of(a("Return pump", "Pump runs for 5 s", 5, "Pump audible"), a("Inlet / outlet valves FL", "Valves cycle", 4, "Wheel blocks / releases when turned by hand"),
                            a("Inlet / outlet valves FR", "Valves cycle", 4, "Wheel blocks / releases when turned by hand")),
                    List.of(s("Brake bleeding (ABS unit)", "Special functions", List.of("Brake fluid reservoir full", "Bleeding device connected"),
                                    List.of("Open bleed screw FL, start pump", "Bleed FR", "Bleed RL", "Bleed RR", "Check pedal"), 20),
                            s("Steering angle sensor calibration", "Adjustments / settings", List.of("Wheels straight ahead", "Wheel alignment OK", "Engine running"),
                                    List.of("Turn steering lock to lock", "Center steering", "Write zero position", "Check angle 0.0° ± 1.5°"), 10)),
                    List.of(d("C0035", "Left front wheel speed sensor circuit", List.of("Sensor air gap / dirt on the tone ring (40 %)", "Sensor faulty (40 %)", "Wiring (20 %)"),
                                    List.of("Compare wheel speeds during a test drive", "Check sensor resistance / signal with the oscilloscope", "Clean tone ring"), "Wheel speed sensor FL", List.of("vfl")),
                            d("C0051", "Steering angle sensor not calibrated", List.of("Calibration lost after alignment / battery (85 %)", "Sensor faulty (15 %)"),
                                    List.of("Perform steering angle sensor calibration"), "Steering angle sensor", List.of("yaw")))),
            new Ecu("EPB", "Electric parking brake", "53", Group.CHASSIS, "UDS / CAN 500 kbit/s", "EPB",
                    List.of(p("epbl", "Motor current left", "A", 0, 0, 1, 0, 0), p("epbr", "Motor current right", "A", 0, 0, 1, 0, 0), p("pad", "Brake pad thickness (calculated)", "mm", 7.5, 0, 1, 3, 14)),
                    List.of(a("Parking brake motors", "Close / open", 6, "Motors audible, caliper pistons move")),
                    List.of(s("Service mode (pad replacement)", "Special functions", List.of("Ignition ON", "Vehicle secured with chocks", "Parking brake released"),
                            List.of("Open parking brake to service position", "Replace pads", "Close parking brake", "Calibrate pad thickness", "Exit service mode"), 15)),
                    List.of(d("C10A4", "Parking brake motor right — current too high", List.of("Caliper seized (60 %)", "Motor faulty (40 %)"),
                            List.of("Run the motors with the actuator test", "Check caliper movement"), "EPB motor right", List.of("epbr")))),
            new Ecu("SRS", "Airbag", "15", Group.SAFETY, "UDS / CAN 500 kbit/s", "*",
                    List.of(p("ra", "Resistance driver airbag", "Ω", 2.6, 0.02, 2, 1.8, 3.8), p("rp", "Resistance passenger airbag", "Ω", 2.5, 0.02, 2, 1.8, 3.8),
                            p("belt", "Seat belt buckle driver", "", 1, 0, 0, 1, 1)),
                    List.of(), List.of(s("Crash data reset", "Special functions", List.of("Airbag components replaced", "Ignition ON"), List.of("Read crash data", "Delete crash data", "Re-read fault memory"), 6)),
                    List.of(d("B0001", "Driver frontal stage 1 deployment control — resistance too high", List.of("Clock spring (70 %)", "Connector under the steering wheel (30 %)"),
                                    List.of("Check resistance of the clock spring (0.1–0.5 Ω)", "Replace clock spring"), "Clock spring", List.of("ra")),
                            d("B1100", "Passenger seat occupancy sensor", List.of("Mat sensor faulty (60 %)", "Connector under the seat (40 %)"),
                                    List.of("Check connector under the passenger seat", "Calibrate seat occupancy"), "Seat occupancy mat", List.of("rp")))),
            new Ecu("BCM", "Body control module", "09", Group.BODY, "UDS / CAN 100 kbit/s", "*",
                    List.of(p("ub", "Battery voltage", "V", 12.6, 0.05, 2, 11.8, 14.8), p("ldr", "Light sensor", "lx", 4800, 200, 0, 0, 20000),
                            p("door", "Doors open", "", 0, 0, 0, 0, 0), p("wiper", "Wiper position", "", 0, 0, 0, 0, 0)),
                    List.of(a("Low beam left / right", "Lamps on", 5, "Lamps lit"), a("Turn signals", "Hazard flash", 5, "All indicators flash"),
                            a("Horn", "Horn sounds 1 s", 2, "Horn audible"), a("Central locking", "Lock / unlock", 4, "All locks move"), a("Wiper motor", "Wipe once", 4, "Wipers move")),
                    List.of(s("Battery registration (BMS)", "Special functions", List.of("New battery installed", "Battery data (Ah, type, part number) available"),
                                    List.of("Enter battery type (AGM / EFB)", "Enter capacity", "Register battery", "Reset state of charge history"), 8),
                            s("Window / sunroof initialisation", "Adjustments / settings", List.of("Battery voltage > 12 V"), List.of("Close window fully, hold 3 s", "Open fully, hold 3 s", "Store end positions"), 8)),
                    List.of(d("B1318", "Battery voltage low", List.of("Battery aged (55 %)", "Quiescent current too high (30 %)", "Alternator (15 %)"),
                                    List.of("Battery test", "Quiescent current measurement (< 50 mA)", "Check charging voltage"), "Battery", List.of("ub")),
                            d("B2477", "Module configuration failure", List.of("Coding lost after battery disconnection (70 %)", "Wrong control unit installed (30 %)"),
                                    List.of("Read and write coding (variant coding)"), "Body control module", List.of()))),
            new Ecu("IPC", "Instrument cluster", "17", Group.INFO, "UDS / CAN 500 kbit/s", "*",
                    List.of(p("odo", "Mileage", "km", 0, 0, 0, 0, 0), p("fuel", "Fuel level", "l", 31, 0, 0, 0, 70), p("oil", "Service interval oil", "km", 0, 0, 0, 0, 0),
                            p("insp", "Service interval inspection", "days", 0, 0, 0, 0, 0)),
                    List.of(a("Gauges and warning lamps", "Needle sweep, all lamps on", 6, "All gauges sweep, all lamps lit")),
                    List.of(s("Service interval reset — oil", "Service interval reset", List.of("Oil change done", "Ignition ON"), List.of("Select oil service", "Reset counter to 15 000 km / 365 days", "Confirm display"), 5),
                            s("Service interval reset — inspection", "Service interval reset", List.of("Inspection done", "Ignition ON"), List.of("Select inspection", "Reset counter to 30 000 km / 730 days", "Confirm display"), 5)),
                    List.of(d("U0100", "Lost communication with ECM/PCM", List.of("CAN line interruption (50 %)", "Low voltage during start (40 %)", "Engine control unit (10 %)"),
                            List.of("Check CAN-High / CAN-Low (2.5 V / 60 Ω)", "Check battery voltage during cranking"), "CAN bus", List.of()))),
            new Ecu("HVAC", "Air conditioning / climate control", "08", Group.BODY, "UDS / CAN 100 kbit/s", "*",
                    List.of(p("evap", "Evaporator temperature", "°C", 4, 0.5, 0, 0, 10), p("prs", "Refrigerant pressure", "bar", 13.5, 0.5, 1, 8, 20), p("cab", "Interior temperature", "°C", 21, 0.2, 1, 10, 35),
                            p("comp", "Compressor current", "A", 0.65, 0.03, 2, 0.3, 0.9)),
                    List.of(a("Blower", "Stages 1 → 7", 8, "Air flow increases"), a("Flap motors", "Basic setting run", 10, "Flaps move to the end stops"), a("Compressor control valve", "100 %", 6, "Pressure rises")),
                    List.of(s("Flap motor basic setting", "Adjustments / settings", List.of("Ignition ON", "Engine OFF"), List.of("Start basic setting", "Learn temperature flaps", "Learn air distribution", "Store"), 10)),
                    List.of(d("B10AD", "Evaporator temperature sensor — signal implausible", List.of("Sensor faulty (70 %)", "Connector (30 %)"),
                            List.of("Compare evaporator temperature with the outside temperature", "Replace sensor"), "Evaporator temperature sensor", List.of("evap")))),
            new Ecu("PDC", "Parking aid", "10", Group.BODY, "UDS / CAN 100 kbit/s", "PDC",
                    List.of(p("s1", "Sensor rear left — distance", "cm", 150, 0, 0, 0, 250), p("s2", "Sensor rear center left — distance", "cm", 150, 0, 0, 0, 250),
                            p("s3", "Sensor rear center right — distance", "cm", 150, 0, 0, 0, 250), p("s4", "Sensor rear right — distance", "cm", 150, 0, 0, 0, 250)),
                    List.of(a("Warning buzzer", "Buzzer sounds", 3, "Buzzer audible")), List.of(),
                    List.of(d("B1018", "Rear left sensor — no signal", List.of("Sensor faulty (60 %)", "Wiring in the bumper (40 %)"),
                            List.of("Check sensor with the actuator test (clicking)", "Check wiring harness in the bumper"), "PDC sensor rear left", List.of("s1")))),
            new Ecu("TPMS", "Tyre pressure monitoring", "65", Group.CHASSIS, "UDS / CAN 100 kbit/s", "*",
                    List.of(p("tfl", "Tyre pressure front left", "bar", 2.3, 0, 1, 2.0, 2.8), p("tfr", "Tyre pressure front right", "bar", 2.3, 0, 1, 2.0, 2.8),
                            p("trl", "Tyre pressure rear left", "bar", 2.2, 0, 1, 2.0, 2.8), p("trr", "Tyre pressure rear right", "bar", 2.2, 0, 1, 2.0, 2.8)),
                    List.of(), List.of(s("TPMS sensor learning", "Adjustments / settings", List.of("Tyre pressures set", "TPMS tool available"),
                            List.of("Activate sensor FL", "Activate sensor FR", "Activate sensor RR", "Activate sensor RL", "Write sensor IDs"), 12)),
                    List.of(d("C2109", "Tyre pressure sensor rear right — no signal", List.of("Sensor battery empty (75 %)", "Sensor not learned (25 %)"),
                            List.of("Read sensor with the TPMS tool", "Replace sensor and learn IDs"), "TPMS sensor RR", List.of("trr")))),
            new Ecu("GW", "Gateway / data bus diagnostic interface", "19", Group.INFO, "UDS / DoIP", "*",
                    List.of(p("can", "CAN drive train — bus state", "", 1, 0, 0, 1, 1), p("ubg", "Supply voltage", "V", 12.6, 0.05, 2, 11.5, 15)),
                    List.of(), List.of(), List.of(d("U0155", "Lost communication with instrument panel cluster", List.of("Sporadic CAN fault during start (70 %)", "Connector cluster (30 %)"),
                            List.of("Clear code and re-check — sporadic codes after jump start are typical"), "CAN bus", List.of()))),
            new Ecu("HRC", "Headlight range control", "55", Group.BODY, "UDS / CAN 100 kbit/s", "LIGHT",
                    List.of(p("lvf", "Level sensor front", "mm", 0, 0.5, 1, -20, 20), p("lvr", "Level sensor rear", "mm", 0, 0.5, 1, -20, 20)),
                    List.of(a("Headlight range motors", "Move up / down", 6, "Light beam moves")),
                    List.of(s("Headlight basic setting", "Adjustments / settings", List.of("Vehicle on level ground, unladen", "Headlight tester in front of the vehicle"),
                            List.of("Move to basic setting", "Adjust headlamps mechanically", "Store basic setting"), 10)),
                    List.of(d("B1A10", "Level sensor rear — signal out of range", List.of("Linkage disconnected (60 %)", "Sensor faulty (40 %)"),
                            List.of("Check sensor linkage at the rear axle", "Replace sensor and perform basic setting"), "Level sensor rear", List.of("lvr")))));

    /** OBD readiness monitors (Mode $01 PID $01). */
    public static final List<String> MONITORS_PETROL = List.of("Misfire", "Fuel system", "Comprehensive components", "Catalyst", "Heated catalyst",
            "Evaporative system", "Oxygen sensor", "Oxygen sensor heater", "EGR / VVT system");
    public static final List<String> MONITORS_DIESEL = List.of("Misfire", "Fuel system", "Comprehensive components", "NMHC catalyst", "NOx / SCR aftertreatment",
            "Boost pressure", "Exhaust gas sensor", "PM filter", "EGR / VVT system");
}
