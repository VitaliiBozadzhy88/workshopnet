package com.workshopnet.server;

import java.sql.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.logging.Logger;

/**
 * Work history of the current year: 6 300 closed orders from January to today with customers
 * (private and fleets, many returning for different reasons), vehicles with full specification
 * and equipment, ownership history, comments, station results with measurements and events.
 * Runs once per database (marker in netman_keys), deterministic.
 */
final class HistorySeed {

    private static final Logger LOG = Logger.getLogger(HistorySeed.class.getName());
    static final int ORDERS = 6300;
    private static final String MARKER = "history_seed_2026";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Connection c;
    private final Random rnd = new Random(2026);
    private final LocalDate today;

    private HistorySeed(Connection c, LocalDate today) {
        this.c = c;
        this.today = today;
    }

    static void install(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM netman_keys WHERE key_name = '" + MARKER + "'")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }
        long t0 = System.currentTimeMillis();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            new HistorySeed(c, LocalDate.now()).run();
            try (PreparedStatement ps = c.prepareStatement("INSERT OR REPLACE INTO netman_keys (key_name, key_data, key_type) VALUES (?, ?, 'seed')")) {
                ps.setString(1, MARKER);
                ps.setString(2, String.valueOf(ORDERS));
                ps.executeUpdate();
            }
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
        LOG.info("History seed: " + ORDERS + " closed orders in " + (System.currentTimeMillis() - t0) + " ms");
    }

    // ------------------------------------------------------------------ catalogue

    /** make, variant, short model, body, doors, seats, engine, ccm, kW, fuel, euro, gearbox, drive, tyres, wheelbase, kg, type key, KBA, WMI, years */
    private static final String[][] MODELS = {
            {"Volkswagen", "Golf VIII 1.5 eTSI Life", "VW Golf VIII", "Hatchback", "5", "5", "DPCA", "1498", "110", "Petrol", "Euro 6d", "7-speed DSG", "Front-wheel drive", "225/45 R17 94W", "2619", "1360", "AU", "0603 BTL", "WVWZZZCDZ", "2020-2025"},
            {"Volkswagen", "Passat Variant 2.0 TDI Business", "VW Passat B8", "Estate", "5", "5", "DTUA", "1968", "110", "Diesel", "Euro 6d", "7-speed DSG", "Front-wheel drive", "215/55 R17 94V", "2786", "1585", "3G", "0603 BMN", "WVWZZZ3CZ", "2016-2023"},
            {"Volkswagen", "Tiguan 2.0 TDI 4MOTION Elegance", "VW Tiguan II", "SUV", "5", "5", "DFHA", "1968", "147", "Diesel", "Euro 6d", "7-speed DSG", "All-wheel drive", "235/55 R18 100V", "2681", "1720", "AD", "0603 BHQ", "WVGZZZ5NZ", "2018-2024"},
            {"Volkswagen", "ID.4 Pro Performance", "VW ID.4", "SUV", "5", "5", "EBJA", "—", "150", "Electric", "Zero emission", "1-speed", "Rear-wheel drive", "235/50 R20 104T", "2771", "2124", "E2", "0603 CDN", "WVGZZZE2Z", "2021-2025"},
            {"Volkswagen", "Polo 1.0 TSI Style", "VW Polo VI", "Hatchback", "5", "5", "DKLA", "999", "70", "Petrol", "Euro 6d", "5-speed manual", "Front-wheel drive", "195/55 R16 87H", "2552", "1150", "AW", "0603 BKW", "WVWZZZAWZ", "2018-2024"},
            {"Audi", "A4 Avant 40 TDI quattro S line", "Audi A4 B9", "Estate", "5", "5", "DTPA", "1968", "150", "Diesel", "Euro 6d", "7-speed S tronic", "All-wheel drive", "245/40 R18 97Y", "2820", "1745", "8W", "0588 BLR", "WAUZZZF4Z", "2019-2024"},
            {"Audi", "Q5 45 TFSI quattro Advanced", "Audi Q5 FY", "SUV", "5", "5", "DPAA", "1984", "195", "Petrol", "Euro 6d", "7-speed S tronic", "All-wheel drive", "235/60 R18 103W", "2819", "1840", "FY", "0588 BGM", "WAUZZZFY0", "2018-2024"},
            {"BMW", "320d Touring xDrive", "BMW 3er G21", "Estate", "5", "5", "B47D20", "1995", "140", "Diesel", "Euro 6d", "8-speed Steptronic", "All-wheel drive", "225/45 R18 95Y", "2851", "1690", "G21", "0005 CPU", "WBA8X1100", "2019-2024"},
            {"BMW", "X3 xDrive20d M Sport", "BMW X3 G01", "SUV", "5", "5", "B47D20", "1995", "140", "Diesel", "Euro 6d", "8-speed Steptronic", "All-wheel drive", "245/50 R19 105W", "2864", "1825", "G01", "0005 CHG", "WBATX3100", "2018-2023"},
            {"Mercedes-Benz", "C 220 d T-Modell Avantgarde", "Mercedes C-Klasse S206", "Estate", "5", "5", "OM654", "1993", "147", "Diesel", "Euro 6e", "9G-TRONIC", "Rear-wheel drive", "225/45 R18 95Y", "2865", "1780", "206", "1313 PBC", "W1K2062041", "2021-2025"},
            {"Mercedes-Benz", "Sprinter 316 CDI Kasten", "Mercedes Sprinter 907", "Van", "4", "3", "OM651", "2143", "120", "Diesel", "Euro 6d", "7G-TRONIC", "Rear-wheel drive", "235/65 R16C 115R", "3665", "2250", "907", "1313 AYM", "WDB9076331", "2018-2024"},
            {"Mercedes-Benz", "A 180 Progressive", "Mercedes A-Klasse W177", "Hatchback", "5", "5", "M282", "1332", "100", "Petrol", "Euro 6d", "7G-DCT", "Front-wheel drive", "205/55 R17 91W", "2729", "1375", "177", "1313 GAH", "W1K1770841", "2018-2024"},
            {"Skoda", "Octavia Combi 2.0 TDI Style", "Skoda Octavia IV", "Estate", "5", "5", "DTRD", "1968", "110", "Diesel", "Euro 6d", "7-speed DSG", "Front-wheel drive", "205/55 R17 91V", "2686", "1480", "NX", "8004 BFZ", "TMBJJ7NXZ", "2020-2025"},
            {"Skoda", "Enyaq iV 80", "Skoda Enyaq", "SUV", "5", "5", "EBJA", "—", "150", "Electric", "Zero emission", "1-speed", "Rear-wheel drive", "235/55 R19 105T", "2765", "2090", "5A", "8004 BHA", "TMBJC7NY0", "2021-2025"},
            {"Ford", "Transit Custom 2.0 EcoBlue Trend", "Ford Transit Custom", "Van", "4", "3", "BKFB", "1995", "96", "Diesel", "Euro 6d", "6-speed manual", "Front-wheel drive", "215/65 R16C 106T", "2933", "2010", "TTF", "8566 BNM", "WF0YXXTTGY", "2017-2023"},
            {"Ford", "Focus Turnier 1.0 EcoBoost Titanium", "Ford Focus IV", "Estate", "5", "5", "M1DA", "999", "92", "Petrol", "Euro 6d", "6-speed manual", "Front-wheel drive", "215/55 R16 97W", "2700", "1355", "DEH", "8566 BJC", "WF0NXXGCHN", "2018-2023"},
            {"Opel", "Corsa F 1.2 Edition", "Opel Corsa F", "Hatchback", "5", "5", "HN05", "1199", "74", "Petrol", "Euro 6d", "6-speed manual", "Front-wheel drive", "195/55 R16 87H", "2538", "1165", "UBP", "0035 BMK", "W0V7D9EDZ", "2020-2025"},
            {"Toyota", "RAV4 2.5 Hybrid AWD Team D", "Toyota RAV4 XA50", "SUV", "5", "5", "A25A-FXS", "2487", "131", "Hybrid", "Euro 6d", "e-CVT", "All-wheel drive", "225/60 R18 100H", "2690", "1745", "XA5", "5013 AHX", "JTMRWRFV2", "2019-2025"},
            {"Tesla", "Model 3 Long Range AWD", "Tesla Model 3", "Saloon", "4", "5", "3D7", "—", "324", "Electric", "Zero emission", "1-speed", "All-wheel drive", "235/45 R18 98W", "2875", "1847", "003", "5YJ0 AAH", "LRW3E7EK0", "2020-2025"},
            {"Renault", "Kangoo Rapid Blue dCi 95", "Renault Kangoo III", "Van", "4", "2", "K9K", "1461", "70", "Diesel", "Euro 6d", "6-speed manual", "Front-wheel drive", "195/65 R15 95T", "2716", "1490", "FW0", "3001 BTU", "VF1FW0000", "2021-2025"},
            {"Hyundai", "Tucson 1.6 T-GDI Hybrid Prime", "Hyundai Tucson NX4", "SUV", "5", "5", "G4FT", "1598", "169", "Hybrid", "Euro 6d", "6-speed automatic", "Front-wheel drive", "235/50 R19 99V", "2755", "1640", "NX4", "8252 BEC", "TMAJ381BL", "2021-2025"},
            {"Seat", "Leon Sportstourer 1.5 eTSI FR", "Seat Leon IV", "Estate", "5", "5", "DPBA", "1498", "110", "Petrol", "Euro 6d", "7-speed DSG", "Front-wheel drive", "225/45 R17 94W", "2686", "1361", "KL", "7593 ABX", "VSSZZZKLZ", "2020-2025"},
    };

    private static final String[][] EQUIPMENT = {
            {"ABS", "ESP", "Driver + passenger airbag", "Isofix", "Climate control", "Cruise control", "Bluetooth hands-free"},
            {"LED headlights", "Matrix LED headlights", "Adaptive cruise control", "Lane assist", "Blind spot monitor", "Park distance control front/rear",
                    "Rear view camera", "360° camera", "Heated seats front", "Heated steering wheel", "Navigation system", "Digital cockpit",
                    "Head-up display", "Keyless entry", "Electric tailgate", "Panoramic sunroof", "Tow bar (detachable)", "Sport suspension",
                    "Adaptive dampers", "Alloy wheels 17\"", "Alloy wheels 18\"", "Alloy wheels 19\"", "Ambient lighting", "Wireless charging",
                    "Apple CarPlay / Android Auto", "Premium sound system", "Tinted rear windows", "Roof rails", "Auxiliary heater", "Winter package"}};

    private static final String[] FIRST = {"Lukas", "Anna", "Jonas", "Sophie", "Felix", "Laura", "Maximilian", "Lea", "Paul", "Hannah", "Leon",
            "Julia", "Finn", "Emma", "Elias", "Mia", "Noah", "Lena", "Tim", "Sarah", "Jan", "Katharina", "Thomas", "Sabine", "Michael",
            "Petra", "Andreas", "Claudia", "Stefan", "Monika", "Markus", "Susanne", "Frank", "Birgit", "Jürgen", "Martina", "Uwe",
            "Andrea", "Klaus", "Heike", "Ralf", "Nicole", "Oliver", "Melanie", "Tobias", "Christina", "Daniel", "Nadine", "Sebastian", "Kerstin"};
    private static final String[] LAST = {"Müller", "Schmidt", "Schneider", "Fischer", "Weber", "Meyer", "Wagner", "Becker", "Schulz", "Hoffmann",
            "Schäfer", "Koch", "Bauer", "Richter", "Klein", "Wolf", "Schröder", "Neumann", "Schwarz", "Zimmermann", "Braun", "Krüger",
            "Hofmann", "Hartmann", "Lange", "Schmitt", "Werner", "Schmitz", "Krause", "Meier", "Lehmann", "Schmid", "Schulze", "Maier",
            "Köhler", "Herrmann", "König", "Walter", "Mayer", "Huber", "Kaiser", "Fuchs", "Peters", "Lang", "Scholz", "Möller", "Weiß",
            "Jung", "Hahn", "Schubert", "Vogel", "Friedrich", "Keller", "Günther", "Frank", "Berger", "Winkler", "Roth", "Beck", "Lorenz"};
    private static final String[] COMPANIES = {"Pflegedienst Sonnenschein GmbH", "Elektro Brandl GmbH", "Bäckerei Huber KG", "Stadtwerke Umland",
            "Kurierdienst Blitz GmbH", "Hausmeisterservice Krämer", "Sanitär Wolf & Sohn", "IT-Systemhaus Nordlicht GmbH",
            "Gärtnerei Grünzeug", "Taxi Zentrale Süd eG", "Malerbetrieb Farbenfroh", "Autovermietung Mobil GmbH", "Getränke Fritz KG",
            "Dachdecker Meisterbetrieb Hoch", "Physiotherapie am Park", "Fahrschule Lenkrad", "Bauunternehmen Stein AG",
            "Catering Genuss GmbH", "Immobilien Schlüssel GmbH", "Apotheke am Markt"};
    private static final String[][] CITIES = {{"München", "80", "M"}, {"Augsburg", "86", "A"}, {"Ingolstadt", "85", "IN"}, {"Freising", "85", "FS"},
            {"Dachau", "85", "DAH"}, {"Erding", "85", "ED"}, {"Starnberg", "82", "STA"}, {"Rosenheim", "83", "RO"}, {"Landshut", "84", "LA"},
            {"Fürstenfeldbruck", "82", "FFB"}, {"Ebersberg", "85", "EBE"}, {"Wolfsburg", "38", "WOB"}};
    private static final String[] STREETS = {"Hauptstraße", "Bahnhofstraße", "Lindenweg", "Schulstraße", "Gartenstraße", "Bergstraße",
            "Kirchplatz", "Am Anger", "Mühlweg", "Rosenstraße", "Leopoldstraße", "Industriestraße", "Waldweg", "Dorfstraße", "Ringstraße"};
    private static final String[] COLORS = {"Black Sapphire", "Mineral White", "Moonstone Grey", "Deep Blue Pearl", "Kings Red", "Reflex Silver",
            "Pure White", "Dolphin Grey", "Mythos Black", "Atlantic Blue", "Graphite Grey", "Glacier White"};
    private static final String[] ADVISORS = {"FS", "LG", "MK", "TB", "SR"};
    private static final String[] TECHS = {"Max Mustermann", "Tobias Reiter", "Ayse Demir", "Jan Kowalski", "Ivan Petrenko", "Lisa Brandner", "Murat Yilmaz"};

    /** DId → position, name, stations, minutes min/max, wages, material. */
    private record Work(String did, int pos, String name, String[] stations, int minM, int maxM, double wages, double material) {}

    private static final Map<String, Work> WORK = new LinkedHashMap<>();
    static {
        w("AWNTXEM030", 10, "Emission - GKAT (Catalytic Converter)", new String[]{"EMISS01", "EMISS02"}, 10, 18, 39, 0);
        w("AWNTXEM050", 10, "Emission - Diesel", new String[]{"EMISS01", "EMISS02"}, 12, 22, 45, 0);
        w("AWNTXBR000", 20, "Brake Test", new String[]{"BRAKE01", "BRAKE02", "BRAKE03"}, 8, 15, 25, 0);
        w("AWNTXSS000", 30, "Toe / Side Slip Test", new String[]{"SLIP01", "SLIP02"}, 2, 5, 9, 0);
        w("AWNTXSP000", 40, "Suspension Test", new String[]{"SUSP01", "SUSP02", "SUSP03"}, 5, 10, 19, 0);
        w("AWNTXOM000", 50, "Oil Change / Management", new String[]{"OIL01", "OIL02"}, 20, 35, 49, 89);
        w("AWNTXWA000", 60, "Wheel Alignment", new String[]{"ALIGN01", "BEISS01", "BOSCH01"}, 25, 55, 89, 0);
        w("AWNTXTI000", 70, "Tyre Inspection", new String[]{"TYRE01"}, 5, 10, 12, 0);
        w("AWNTXWB000", 80, "Wheel Balancing", new String[]{"BALANC01", "BALANC02", "BALANC03"}, 15, 28, 39, 6);
        w("AWNTXML000", 90, "Tyre Change", new String[]{"TYRE01"}, 20, 40, 49, 0);
        w("AWNTXBF000", 120, "Brake Fluid Check", new String[]{"LIFT02"}, 15, 25, 39, 19);
        w("AWNTXEL000", 130, "Electrical Measurement", new String[]{"DIAG01"}, 5, 15, 19, 0);
        w("AWNTXDG000", 140, "Diagnosis", new String[]{"DIAG01", "DIAG02", "DIAG03"}, 15, 45, 69, 0);
        w("AWNTXCM000", 150, "Car Measuring", new String[]{"ALIGN01"}, 60, 110, 189, 0);
        w("AWNTXNL000", 220, "Noise Level Test", new String[]{"NOISE01"}, 10, 20, 29, 0);
        w("AWNTXPT000", 180, "Power Test", new String[]{"DYNO01", "DYNO02"}, 20, 40, 79, 0);
        w("AWNTXTF000", 110, "ATF Service", new String[]{"ATF01"}, 45, 80, 119, 129);
        w("AWNTXAC000", 170, "AC Service", new String[]{"AC01", "AC02", "AC03"}, 40, 60, 89, 45);
        w("AWNTXTP000", 200, "Tyre Pressure / TPMS", new String[]{"TPMS01"}, 5, 15, 15, 0);
        w("AWNTXHL000", 240, "Headlight Test", new String[]{"HEAD01", "HEAD02", "HEAD03"}, 5, 10, 12, 0);
        w("AWNTXVI000", 250, "Visual Inspection", new String[]{"VIS01"}, 15, 30, 59, 0);
        w("AWNTXCT000", 230, "Coating Thickness", new String[]{"COAT01"}, 10, 20, 39, 0);
    }

    private static void w(String did, int pos, String name, String[] st, int a, int b, double wages, double mat) {
        WORK.put(did, new Work(did, pos, name, st, a, b, wages, mat));
    }

    /** Reasons for a visit: name, work list, base weight. */
    private record Reason(String name, String[] works, double weight) {}

    private static final Reason[] REASONS = {
            new Reason("Annual service", new String[]{"AWNTXOM000", "AWNTXVI000", "AWNTXTI000", "AWNTXEL000", "?AWNTXBF000"}, 22),
            new Reason("HU/AU preparation", new String[]{"EM", "AWNTXBR000", "AWNTXHL000", "AWNTXSP000", "AWNTXSS000", "AWNTXVI000"}, 16),
            new Reason("Seasonal tyre change", new String[]{"AWNTXML000", "AWNTXWB000", "AWNTXTI000", "AWNTXTP000", "?AWNTXWA000"}, 18),
            new Reason("Pulls to one side / uneven tyre wear", new String[]{"AWNTXWA000", "AWNTXSS000", "AWNTXTI000", "?AWNTXSP000"}, 9),
            new Reason("Brake noise / brake service", new String[]{"AWNTXBR000", "AWNTXBF000", "AWNTXVI000"}, 8),
            new Reason("Exhaust too loud / rattling", new String[]{"AWNTXNL000", "?AWNTXVI000"}, 3),
            new Reason("Loss of power / tuning check", new String[]{"AWNTXPT000", "?AWNTXDG000"}, 3),
            new Reason("Harsh / delayed gear shifts", new String[]{"AWNTXTF000", "?AWNTXDG000"}, 3),
            new Reason("AC not cooling", new String[]{"AWNTXAC000", "?AWNTXEL000"}, 6),
            new Reason("Warning light / diagnosis", new String[]{"AWNTXDG000", "AWNTXEL000"}, 8),
            new Reason("Lighting check", new String[]{"AWNTXHL000", "?AWNTXEL000"}, 4),
            new Reason("Accident damage check", new String[]{"AWNTXCM000", "AWNTXWA000", "AWNTXSP000", "AWNTXVI000"}, 2),
            new Reason("Fleet safety check", new String[]{"AWNTXBR000", "AWNTXSP000", "AWNTXHL000", "AWNTXTI000", "AWNTXVI000"}, 5),
    };

    private static final String[] COMMENTS = {
            "Customer waits in the lounge — please call when ready.", "Pick-up after 17:00, key in the key box.",
            "Customer reports vibration at 120 km/h.", "Winter tyres stored in the tyre hotel, rack %s.",
            "Offer for new brake discs sent by e-mail.", "Customer declined additional work — recommend next visit.",
            "Replacement car requested.", "Invoice to fleet manager, PO number on file.", "Steering wheel off-centre after tyre change — checked.",
            "Customer happy with the result, wants reminder for HU in %s.", "Tyre tread below 3 mm on rear axle — customer informed.",
            "Battery weak in cold start test — offered replacement.", "Warranty case — documents sent to the importer."};

    // ------------------------------------------------------------------ generation state

    private static final class Customer {
        String ref, name, company, contact, type, city, cityCode, zip, street, phone, mobile, email, since, pref, payment;
        boolean consent;
        final List<Vehicle> vehicles = new ArrayList<>();
        LocalDate lastVisit;
    }

    private static final class Vehicle {
        String vin, plate, color, firstReg, nextInspection;
        String[] m;
        int mileage, yearly;
        List<String> equipment;
        Customer owner;
        LocalDate lastVisit;
    }

    private final List<Customer> customers = new ArrayList<>();
    private int custSeq = 30000, orderSeq;
    private final Set<String> plates = new HashSet<>(), vins = new HashSet<>();
    private PreparedStatement psOrder, psPos, psResult, psEvent, psComment;

    private void run() throws SQLException {
        prepare();
        LocalDate start = LocalDate.of(today.getYear(), 1, 2);
        LocalDate end = today.minusDays(1);
        List<LocalDate> days = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            if (d.getDayOfWeek() == DayOfWeek.SUNDAY || isHoliday(d)) continue;
            double wgt = d.getDayOfWeek() == DayOfWeek.SATURDAY ? 0.45 : 1.0;
            int m = d.getMonthValue();
            if (m == 3 || m == 4 || m == 10 || m == 11) wgt *= 1.35;
            if (m == 8) wgt *= 0.75;
            if (m == 12 && d.getDayOfMonth() > 20) wgt *= 0.6;
            days.add(d);
            weights.add(wgt);
        }
        double sum = weights.stream().mapToDouble(Double::doubleValue).sum();
        double acc = 0;
        int made = 0;
        for (int i = 0; i < days.size(); i++) {
            acc += weights.get(i) / sum * ORDERS;
            int target = i == days.size() - 1 ? ORDERS : (int) Math.round(acc);
            int n = target - made;
            List<Integer> arrivals = new ArrayList<>();
            for (int k = 0; k < n; k++) arrivals.add(7 * 60 + 15 + rnd.nextInt(8 * 60 + 30));
            Collections.sort(arrivals);
            for (int a : arrivals) order(days.get(i), a);
            made = target;
        }
        writeMasterData();
    }

    private boolean isHoliday(LocalDate d) {
        int m = d.getMonthValue(), day = d.getDayOfMonth();
        return (m == 1 && day == 6) || (m == 5 && day == 1) || (m == 10 && day == 3) || (m == 11 && day == 1)
                || (m == 12 && (day == 24 || day == 25 || day == 26 || day == 31));
    }

    private void prepare() throws SQLException {
        psOrder = c.prepareStatement("""
                INSERT OR REPLACE INTO orders (order_no, brand_id, country_code, dealer, order_type_code, order_type_action, order_type_type,
                status, date, service_advisor, customer_ref, vehicle_ref, license_plate, owner_name, vehicle_model, type_key, kba_code,
                gross_amount, tax_amount, wages_amount, material_amount, agency_goods_amount, created_at, updated_at)
                VALUES (?, 'V', 'DEU', '47111', ?, ?, ?, 'Closed', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)""");
        psPos = c.prepareStatement("""
                INSERT OR REPLACE INTO order_positions (order_no, position, did, description, status, result, started_by, started_at, finished_at)
                VALUES (?, ?, ?, ?, 'Closed', ?, ?, ?, ?)""");
        psResult = c.prepareStatement("""
                INSERT INTO test_results (order_no, position, did, dloc_sender, result, result_flag, xml_data, received_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""");
        psEvent = c.prepareStatement("INSERT INTO events (ts, type, order_no, position, did, dloc, details) VALUES (?, ?, ?, ?, ?, ?, ?)");
        psComment = c.prepareStatement("INSERT INTO customer_comments (ts, customer_ref, vin, order_no, author, text) VALUES (?, ?, ?, ?, ?, ?)");
    }

    // ------------------------------------------------------------------ one order

    private void order(LocalDate day, int arrivalMin) throws SQLException {
        Vehicle v = pickVehicle(day);
        Customer cu = v.owner;
        Reason reason = pickReason(day, v);
        List<String> works = new ArrayList<>();
        for (String w : reason.works()) {
            boolean optional = w.startsWith("?");
            String d = optional ? w.substring(1) : w;
            if (d.equals("EM")) d = isDiesel(v) ? "AWNTXEM050" : "AWNTXEM030";
            if (isElectric(v) && (d.startsWith("AWNTXEM") || d.equals("AWNTXOM000"))) continue;
            if (optional && rnd.nextDouble() > 0.35) continue;
            if (!works.contains(d)) works.add(d);
        }
        if (works.isEmpty()) works.add("AWNTXVI000");
        if (rnd.nextDouble() < 0.12 && !works.contains("AWNTXTI000")) works.add("AWNTXTI000");
        works.sort(Comparator.comparingInt(d -> WORK.get(d).pos()));

        String no = String.format("%02d%06d", day.getYear() % 100, ++orderSeq);
        v.mileage += (int) (v.yearly * Math.max(14, v.lastVisit == null ? 120 : java.time.temporal.ChronoUnit.DAYS.between(v.lastVisit, day)) / 365.0);
        v.lastVisit = day;
        cu.lastVisit = day;
        String advisor = ADVISORS[rnd.nextInt(ADVISORS.length)];
        LocalDateTime arrival = day.atStartOfDay().plusMinutes(arrivalMin);
        event(arrival, "CREATED", no, 0, null, "DMS", reason.name() + " · " + works.size() + " position(s)");

        LocalDateTime t = arrival.plusMinutes(10 + rnd.nextInt(35));
        double wages = 0, material = 0;
        for (String d : works) {
            Work wk = WORK.get(d);
            String station = wk.stations()[rnd.nextInt(wk.stations().length)];
            int dur = wk.minM() + rnd.nextInt(wk.maxM() - wk.minM() + 1);
            LocalDateTime st = t, fin = t.plusMinutes(dur);
            String tech = TECHS[Math.floorMod(station.hashCode() + day.getDayOfYear() % 3, TECHS.length)];
            Meas m = measurements(d, v, st, fin, tech, station);
            String result = m.ok ? "OK" : "NOT_OK";
            psPos.setString(1, no);
            psPos.setInt(2, wk.pos());
            psPos.setString(3, d);
            psPos.setString(4, wk.name());
            psPos.setString(5, result);
            psPos.setString(6, station);
            psPos.setString(7, st.format(TS));
            psPos.setString(8, fin.format(TS));
            psPos.addBatch();
            psResult.setString(1, no);
            psResult.setInt(2, wk.pos());
            psResult.setString(3, d);
            psResult.setString(4, station);
            psResult.setString(5, result);
            psResult.setString(6, result);
            psResult.setString(7, m.xml);
            psResult.setString(8, fin.format(TS));
            psResult.addBatch();
            event(st, "CLAIMED", no, wk.pos(), d, station, "New → Active");
            event(fin, "RESULT", no, wk.pos(), d, station, result);
            wages += wk.wages() * (0.9 + rnd.nextDouble() * 0.25);
            material += wk.material() * (0.85 + rnd.nextDouble() * 0.5);
            if (!m.ok && rnd.nextDouble() < 0.5) material += 40 + rnd.nextInt(260);
            t = fin.plusMinutes(2 + rnd.nextInt(12));
        }
        wages = round(wages);
        material = round(material);
        double net = wages + material, tax = round(net * 0.19), gross = round(net + tax);
        boolean warranty = rnd.nextDouble() < 0.035;
        String[] m = v.m;
        int i = 1;
        psOrder.setString(i++, no);
        psOrder.setString(i++, warranty ? "G" : "N");
        psOrder.setString(i++, warranty ? "Warranty" : "Normal");
        psOrder.setString(i++, warranty ? "Warranty" : "Normal");
        psOrder.setString(i++, day.toString());
        psOrder.setString(i++, advisor);
        psOrder.setString(i++, cu.ref);
        psOrder.setString(i++, v.vin);
        psOrder.setString(i++, v.plate);
        psOrder.setString(i++, cu.company != null ? cu.company : cu.name);
        psOrder.setString(i++, m[2]);
        psOrder.setString(i++, m[16]);
        psOrder.setString(i++, m[17]);
        psOrder.setDouble(i++, warranty ? 0 : gross);
        psOrder.setDouble(i++, warranty ? 0 : tax);
        psOrder.setDouble(i++, wages);
        psOrder.setDouble(i++, material);
        psOrder.setString(i++, arrival.format(TS));
        psOrder.setString(i, t.format(TS));
        psOrder.addBatch();

        if (rnd.nextDouble() < 0.13) {
            String text = COMMENTS[rnd.nextInt(COMMENTS.length)];
            text = text.contains("%s") ? String.format(text, text.contains("rack") ? "C-" + (10 + rnd.nextInt(60)) : v.nextInspection) : text;
            psComment.setString(1, arrival.plusMinutes(5).format(TS));
            psComment.setString(2, cu.ref);
            psComment.setString(3, v.vin);
            psComment.setString(4, no);
            psComment.setString(5, advisor);
            psComment.setString(6, text);
            psComment.addBatch();
        }
        if (orderSeq % 500 == 0) flush();
    }

    private void flush() throws SQLException {
        psOrder.executeBatch();
        psPos.executeBatch();
        psResult.executeBatch();
        psEvent.executeBatch();
        psComment.executeBatch();
    }

    private void event(LocalDateTime ts, String type, String no, int pos, String did, String dloc, String details) throws SQLException {
        psEvent.setString(1, ts.format(TS));
        psEvent.setString(2, type);
        psEvent.setString(3, no);
        psEvent.setInt(4, pos);
        psEvent.setString(5, did);
        psEvent.setString(6, dloc);
        psEvent.setString(7, details);
        psEvent.addBatch();
    }

    private Reason pickReason(LocalDate day, Vehicle v) {
        double[] w = new double[REASONS.length];
        double total = 0;
        int m = day.getMonthValue();
        for (int i = 0; i < REASONS.length; i++) {
            double x = REASONS[i].weight();
            String n = REASONS[i].name();
            if (n.startsWith("Seasonal")) x *= (m == 3 || m == 4 || m == 10 || m == 11) ? 3.5 : (m == 5 || m == 9 || m == 12) ? 0.8 : 0.15;
            if (n.startsWith("AC")) x *= (m >= 5 && m <= 8) ? 2.6 : 0.25;
            if (n.startsWith("Lighting")) x *= (m <= 2 || m >= 10) ? 2.0 : 0.6;
            if (n.startsWith("Fleet") && v.owner.company == null) x = 0;
            w[i] = x;
            total += x;
        }
        double r = rnd.nextDouble() * total;
        for (int i = 0; i < w.length; i++) {
            r -= w[i];
            if (r <= 0) return REASONS[i];
        }
        return REASONS[0];
    }

    // ------------------------------------------------------------------ customers & vehicles

    private Vehicle pickVehicle(LocalDate day) {
        if (!customers.isEmpty() && rnd.nextDouble() < 0.42) {
            for (int tries = 0; tries < 12; tries++) {
                Customer cu = customers.get(rnd.nextInt(customers.size()));
                Vehicle v = cu.vehicles.get(rnd.nextInt(cu.vehicles.size()));
                if (v.lastVisit == null || v.lastVisit.isBefore(day.minusDays(cu.company != null ? 10 : 28))) return v;
            }
        }
        Customer cu = newCustomer(day);
        return cu.vehicles.get(rnd.nextInt(cu.vehicles.size()));
    }

    private Customer newCustomer(LocalDate day) {
        Customer cu = new Customer();
        cu.ref = String.valueOf(++custSeq);
        String[] city = CITIES[rnd.nextInt(CITIES.length)];
        cu.city = city[0];
        cu.zip = city[1] + String.format("%03d", rnd.nextInt(1000));
        cu.cityCode = city[2];
        cu.street = STREETS[rnd.nextInt(STREETS.length)] + " " + (1 + rnd.nextInt(140));
        boolean company = rnd.nextDouble() < 0.09;
        String first = FIRST[rnd.nextInt(FIRST.length)], last = LAST[rnd.nextInt(LAST.length)];
        cu.name = first + " " + last;
        cu.mobile = "+49 1" + (5 + rnd.nextInt(3)) + rnd.nextInt(10) + " " + (1000000 + rnd.nextInt(8999999));
        if (company) {
            cu.company = COMPANIES[rnd.nextInt(COMPANIES.length)];
            if (customers.stream().anyMatch(x -> cu.company.equals(x.company))) cu.company = cu.company.replace(" GmbH", "") + " " + cu.city;
            cu.contact = cu.name;
            cu.type = "Fleet";
            cu.phone = "+49 " + (80 + rnd.nextInt(20)) + " " + (100000 + rnd.nextInt(899999));
            cu.email = "fuhrpark@" + cu.company.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "").substring(0, Math.min(14, cu.company.length())) + ".example.de";
            cu.payment = "30 days net";
            cu.pref = "E-mail";
        } else {
            cu.type = "Private";
            cu.phone = rnd.nextBoolean() ? "+49 " + (80 + rnd.nextInt(20)) + " " + (100000 + rnd.nextInt(899999)) : null;
            cu.email = ascii(first + "." + last).toLowerCase(Locale.ROOT) + (rnd.nextInt(90) + 10) + "@example.de";
            cu.payment = rnd.nextBoolean() ? "Cash / card" : "Invoice 14 days";
            cu.pref = new String[]{"Phone", "SMS", "E-mail", "WhatsApp"}[rnd.nextInt(4)];
        }
        cu.since = rnd.nextDouble() < 0.55 ? day.toString() : LocalDate.of(2009 + rnd.nextInt(17), 1 + rnd.nextInt(12), 1 + rnd.nextInt(28)).toString();
        cu.consent = rnd.nextDouble() < 0.7;
        int nVeh = company ? 2 + rnd.nextInt(9) : (rnd.nextDouble() < 0.12 ? 2 : 1);
        for (int k = 0; k < nVeh; k++) cu.vehicles.add(newVehicle(cu, company));
        customers.add(cu);
        return cu;
    }

    private Vehicle newVehicle(Customer cu, boolean fleet) {
        Vehicle v = new Vehicle();
        String[] m;
        do {
            m = MODELS[rnd.nextInt(MODELS.length)];
        } while (fleet && rnd.nextDouble() < 0.5 && !"Van".equals(m[3]) && !"Estate".equals(m[3]));
        v.m = m;
        String[] yr = m[19].split("-");
        int year = Integer.parseInt(yr[0]) + rnd.nextInt(Integer.parseInt(yr[1]) - Integer.parseInt(yr[0]) + 1);
        v.firstReg = LocalDate.of(year, 1 + rnd.nextInt(12), 1 + rnd.nextInt(28)).toString();
        v.yearly = fleet ? 25000 + rnd.nextInt(30000) : 8000 + rnd.nextInt(17000);
        v.mileage = Math.max(500, (today.getYear() - year) * v.yearly + rnd.nextInt(5000));
        do {
            v.vin = m[18] + randomChars(17 - m[18].length());
        } while (!vins.add(v.vin));
        do {
            v.plate = cu.cityCode + " " + (char) ('A' + rnd.nextInt(26)) + (rnd.nextBoolean() ? String.valueOf((char) ('A' + rnd.nextInt(26))) : "")
                    + " " + (1 + rnd.nextInt(9999)) + ("Electric".equals(m[9]) ? "E" : "");
        } while (!plates.add(v.plate));
        v.color = COLORS[rnd.nextInt(COLORS.length)];
        v.nextInspection = (today.getYear() + 1) + "-" + String.format("%02d", 1 + rnd.nextInt(12));
        List<String> eq = new ArrayList<>(List.of(EQUIPMENT[0]));
        List<String> extra = new ArrayList<>(List.of(EQUIPMENT[1]));
        Collections.shuffle(extra, rnd);
        eq.addAll(extra.subList(0, 4 + rnd.nextInt(10)));
        if ("Electric".equals(m[9])) eq.add("Heat pump");
        v.equipment = eq;
        v.owner = cu;
        return v;
    }

    private String randomChars(int n) {
        String a = "ABCDEFGHJKLMNPRSTUVWXYZ0123456789";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(a.charAt(rnd.nextInt(a.length())));
        return b.toString();
    }

    private static String ascii(String s) {
        return s.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss").replace("Ä", "Ae").replace("Ö", "Oe").replace("Ü", "Ue");
    }

    private void writeMasterData() throws SQLException {
        flush();
        try (PreparedStatement pv = c.prepareStatement("""
                INSERT OR REPLACE INTO vehicles (vin, license_plate, brand_id, country_code, dealer, owner_name, model, type_key, kba_code,
                year_of_manufacture, origin, make, variant, body, doors, seats, engine_code, displacement, power_kw, fuel, emission_class,
                transmission, drive, color, first_registration, mileage, tyres_front, tyres_rear, wheelbase, curb_weight, next_inspection, equipment)
                VALUES (?, ?, 'V', 'DEU', '47111', ?, ?, ?, ?, ?, 'DMS', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""");
             PreparedStatement pc = c.prepareStatement("""
                INSERT OR REPLACE INTO customers (customer_ref, name, type, company, contact_person, phone, mobile, email, street, zip, city,
                country, since, preferred_contact, language, marketing_consent, payment_terms, notes)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DE', ?, ?, 'de', ?, ?, ?)""");
             PreparedStatement po = c.prepareStatement(
                     "INSERT INTO vehicle_owners (vin, owner_name, customer_ref, from_date, to_date, mileage_at_purchase, note) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            for (Customer cu : customers) {
                int i = 1;
                pc.setString(i++, cu.ref);
                pc.setString(i++, cu.company != null ? cu.company : cu.name);
                pc.setString(i++, cu.type);
                pc.setString(i++, cu.company);
                pc.setString(i++, cu.contact);
                pc.setString(i++, cu.phone);
                pc.setString(i++, cu.mobile);
                pc.setString(i++, cu.email);
                pc.setString(i++, cu.street);
                pc.setString(i++, cu.zip);
                pc.setString(i++, cu.city);
                pc.setString(i++, cu.since);
                pc.setString(i++, cu.pref);
                pc.setString(i++, cu.consent ? "Yes" : "No");
                pc.setString(i++, cu.payment);
                pc.setString(i, cu.company != null ? "Fleet of " + cu.vehicles.size() + " vehicles; invoices to the fleet manager." : null);
                pc.addBatch();
                for (Vehicle v : cu.vehicles) {
                    String[] m = v.m;
                    i = 1;
                    pv.setString(i++, v.vin);
                    pv.setString(i++, v.plate);
                    pv.setString(i++, cu.company != null ? cu.company : cu.name);
                    pv.setString(i++, m[2]);
                    pv.setString(i++, m[16]);
                    pv.setString(i++, m[17]);
                    pv.setString(i++, v.firstReg.substring(0, 4));
                    pv.setString(i++, m[0]);
                    pv.setString(i++, m[1]);
                    pv.setString(i++, m[3]);
                    pv.setString(i++, m[4]);
                    pv.setString(i++, m[5]);
                    pv.setString(i++, m[6]);
                    pv.setString(i++, "—".equals(m[7]) ? "—" : m[7] + " cm³");
                    pv.setString(i++, m[8]);
                    pv.setString(i++, m[9]);
                    pv.setString(i++, m[10]);
                    pv.setString(i++, m[11]);
                    pv.setString(i++, m[12]);
                    pv.setString(i++, v.color);
                    pv.setString(i++, v.firstReg);
                    pv.setString(i++, String.valueOf(v.mileage));
                    pv.setString(i++, m[13]);
                    pv.setString(i++, m[13]);
                    pv.setString(i++, m[14] + " mm");
                    pv.setString(i++, m[15] + " kg");
                    pv.setString(i++, v.nextInspection);
                    pv.setString(i, String.join(";", v.equipment));
                    pv.addBatch();
                    owners(po, v, cu);
                }
            }
            pc.executeBatch();
            pv.executeBatch();
            po.executeBatch();
        }
    }

    private void owners(PreparedStatement po, Vehicle v, Customer cu) throws SQLException {
        LocalDate reg = LocalDate.parse(v.firstReg);
        String current = cu.company != null ? cu.company : cu.name;
        LocalDate from = reg;
        boolean used = cu.company == null && reg.isBefore(today.minusYears(2)) && rnd.nextDouble() < 0.55;
        if (used) {
            LocalDate bought = reg.plusDays(400 + rnd.nextInt((int) Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(reg, today) - 420)));
            String prev = rnd.nextDouble() < 0.3 ? "Leasing return (" + v.m[0] + " Bank)" : FIRST[rnd.nextInt(FIRST.length)] + " " + LAST[rnd.nextInt(LAST.length)];
            owner(po, v.vin, prev, null, reg.toString(), bought.toString(), "12", "First owner");
            int km = (int) (java.time.temporal.ChronoUnit.DAYS.between(reg, bought) * v.yearly / 365.0);
            owner(po, v.vin, current, cu.ref, bought.toString(), null, String.valueOf(km), "Bought used");
        } else {
            owner(po, v.vin, current, cu.ref, from.toString(), null, "10", cu.company != null ? "Fleet vehicle" : "New vehicle");
        }
    }

    private static void owner(PreparedStatement po, String vin, String name, String ref, String from, String to, String km, String note) throws SQLException {
        po.setString(1, vin);
        po.setString(2, name);
        po.setString(3, ref);
        po.setString(4, from);
        po.setString(5, to);
        po.setString(6, km);
        po.setString(7, note);
        po.addBatch();
    }

    private static boolean isDiesel(Vehicle v) { return "Diesel".equals(v.m[9]); }

    private static boolean isElectric(Vehicle v) { return "Electric".equals(v.m[9]); }

    private static double round(double d) { return Math.round(d * 100) / 100.0; }

    // ------------------------------------------------------------------ measurements

    private record Meas(String xml, boolean ok) {}

    /** One measured value: group, name, unit, min, max, nominal, spread, before/after adjustment. */
    private Meas measurements(String did, Vehicle v, LocalDateTime st, LocalDateTime fin, String tech, String station) {
        boolean bad = rnd.nextDouble() < 0.11;
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(tech).append("\" STATION=\"").append(station).append("\" MODEL=\"").append(stationModel(station))
                .append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(v.m[0] + " " + v.m[1])).append("\" STARTED=\"").append(st.format(TS))
                .append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        int badIndex = -1;
        List<String[]> rows = new ArrayList<>();
        switch (did.substring(5, 7)) {
            case "WA", "CM" -> {
                String[] wheels = {"Front left", "Front right", "Rear left", "Rear right"};
                for (int wI = 0; wI < 4; wI++) {
                    boolean front = wI < 2;
                    rows.add(adj(wheels[wI], "Camber", front ? -1.0 : -1.83, front ? 0.0 : -0.83, "°"));
                    if (front) rows.add(adj(wheels[wI], "Caster", 6.5, 8.0, "°"));
                    rows.add(adj(wheels[wI], "Toe", front ? 0.0 : 0.08, front ? 0.17 : 0.25, "°"));
                }
                rows.add(val("Axle", "Front total toe", 0.0, 0.33, "°"));
                rows.add(val("Axle", "Rear total toe", 0.17, 0.5, "°"));
                rows.add(val("Axle", "Thrust angle", -0.25, 0.25, "°"));
                rows.add(val("Dimensions", "Wheelbase difference", -5, 5, "mm"));
            }
            case "BR" -> {
                for (String ax : new String[]{"Front axle", "Rear axle"}) {
                    boolean f = ax.startsWith("F");
                    rows.add(val(ax, "Brake force left", f ? 2.2 : 1.1, f ? 4.8 : 2.6, "kN"));
                    rows.add(val(ax, "Brake force right", f ? 2.2 : 1.1, f ? 4.8 : 2.6, "kN"));
                    rows.add(val(ax, "Imbalance", 0, 25, "%"));
                    rows.add(val(ax, "Rolling resistance", 0, 0.3, "kN"));
                }
                rows.add(val("Vehicle", "Service brake efficiency", 58, 100, "%"));
                rows.add(val("Vehicle", "Parking brake efficiency", 18, 60, "%"));
            }
            case "EM" -> {
                if (did.equals("AWNTXEM050")) {
                    rows.add(val("Exhaust", "Opacity k", 0, 0.7, "1/m"));
                    rows.add(val("Exhaust", "Idle speed", 700, 900, "rpm"));
                    rows.add(val("Exhaust", "Cut-off speed", 4200, 5200, "rpm"));
                    rows.add(val("Exhaust", "Oil temperature", 80, 110, "°C"));
                } else {
                    rows.add(val("Exhaust", "CO idle", 0, 0.3, "%vol"));
                    rows.add(val("Exhaust", "CO high idle", 0, 0.2, "%vol"));
                    rows.add(val("Exhaust", "Lambda", 0.97, 1.03, ""));
                    rows.add(val("Exhaust", "HC", 0, 100, "ppm"));
                    rows.add(val("Exhaust", "Oil temperature", 80, 110, "°C"));
                }
                rows.add(val("OBD", "Stored fault codes", 0, 0, ""));
            }
            case "SS" -> {
                for (String ax : new String[]{"Front axle", "Rear axle"}) {
                    rows.add(val(ax, "Drive-over speed", 5.0, 7.0, "km/h"));
                    rows.add(val(ax, "Side slip", -7, 7, "m/km"));
                }
            }
            case "SP" -> {
                boolean lehr = "SUSP03".equals(station);
                for (String ax : new String[]{"Front axle", "Rear axle"}) {
                    rows.add(val(ax, "Axle weight", ax.startsWith("F") ? 760 : 520, ax.startsWith("F") ? 1050 : 780, "kg"));
                    for (String sd : new String[]{"left", "right"}) {
                        if (lehr) {
                            rows.add(val(ax, "Damping ratio (Lehr) " + sd, 0.10, 0.34, ""));
                            rows.add(val(ax, "Natural frequency " + sd, 6.6, 8.4, "Hz"));
                        } else {
                            rows.add(val(ax, "Adhesion (EUSAMA) " + sd, 40, 92, "%"));
                            rows.add(val(ax, "Resonance frequency " + sd, 13, 17, "Hz"));
                        }
                    }
                    rows.add(val(ax, "Difference left/right", 0, lehr ? 25 : 20, "%"));
                }
            }
            case "TI" -> {
                for (String wh : new String[]{"Front left", "Front right", "Rear left", "Rear right"}) {
                    rows.add(val(wh, "Tread depth", 3.0, 9.0, "mm"));
                    rows.add(val(wh, "Pressure", 2.1, 2.9, "bar"));
                }
            }
            case "WB" -> {
                for (String wh : new String[]{"Front left", "Front right", "Rear left", "Rear right"}) {
                    rows.add(val(wh, "Rim diameter", 15, 19, "in"));
                    rows.add(adj(wh, "Imbalance inner", 0, 5, "g"));
                    rows.add(adj(wh, "Imbalance outer", 0, 5, "g"));
                    rows.add(val(wh, "Weights applied", 10, 80, "g"));
                }
            }
            case "ML" -> {
                for (String wh : new String[]{"Front left", "Front right", "Rear left", "Rear right"}) rows.add(val(wh, "Torque", 110, 140, "Nm"));
                rows.add(val("Tyres", "DOT age", 0, 6, "years"));
            }
            case "CT" -> {
                for (String p : new String[]{"Bonnet", "Roof", "Front left door", "Front right door", "Boot lid"}) rows.add(val("Body panels", p + " · average", 95, 165, "µm"));
            }
            case "VI" -> {
                for (String wh : new String[]{"Tread depth front left", "Tread depth front right", "Tread depth rear right", "Tread depth rear left"}) rows.add(val("Wheels & tyres", wh, 3.2, 7.5, "mm"));
                rows.add(val("Brakes", "Brake pads front", 4.5, 10, "mm"));
                rows.add(val("Engine bay", "Battery state of health", 70, 98, "%"));
            }
            case "TP" -> {
                for (String wh : new String[]{"Front left", "Front right", "Rear right", "Rear left"}) {
                    rows.add(val(wh, "Tyre pressure (cold)", 2.1, 2.6, "bar"));
                    rows.add(val(wh, "Sensor battery", 20, 100, "%"));
                }
            }
            case "OM" -> {
                rows.add(val("Engine oil", "Quantity filled", 3.5, 6.5, "l"));
                rows.add(val("Engine oil", "Level after service", 90, 100, "%"));
                rows.add(val("Service", "Service interval reset", 1, 1, ""));
            }
            case "BF" -> {
                rows.add(val("Brake fluid", "Boiling point", 180, 280, "°C"));
                rows.add(val("Brake fluid", "Water content", 0, 3, "%"));
            }
            case "DG" -> {
                String[] codes = {"P0171 System too lean (bank 1)", "C0051 Steering angle sensor not calibrated", "B1318 Battery voltage low",
                        "U0155 Lost communication with instrument panel cluster", "P0420 Catalyst system efficiency below threshold (bank 1)", "C2109 Tyre pressure sensor rear right — no signal"};
                rows.add(val("Vehicle / connection", "Battery voltage at VCI", 12.2, 12.8, "V"));
                int units = 9 + rnd.nextInt(4);
                rows.add(new String[]{"Vehicle / connection", "Control units scanned", String.valueOf(units), String.valueOf(units), String.valueOf(units), String.valueOf(units), "ECU", "true"});
                int n = rnd.nextInt(3);
                rows.add(new String[]{"Vehicle / connection", "Stored fault codes", String.valueOf(n), "0", "0", "0", "DTC", "true"});
                for (int i = 0; i < n; i++) {
                    String c = codes[rnd.nextInt(codes.length)];
                    rows.add(new String[]{"Fault memory", c, rnd.nextBoolean() ? "active / static (" + (1 + rnd.nextInt(20)) + "×)" : "passive / stored (" + (1 + rnd.nextInt(9)) + "×)",
                            "repaired, cleared", "no fault", "no fault", "DTC", "true"});
                }
                rows.add(new String[]{"OBD", "MIL status", "OFF", "OFF", "OFF", "OFF", "state", "true"});
                rows.add(new String[]{"OBD", "Readiness monitors complete", "9", String.valueOf(n > 0 ? 3 : 9), "0", "9", "monitors", "true"});
                rows.add(val("Actual values · engine", "Engine speed", 740, 820, "rpm"));
                rows.add(val("Actual values · engine", "Coolant temperature", 86, 96, "°C"));
            }
            case "EL" -> {
                rows.add(val("Battery", "Open circuit voltage", 12.4, 12.9, "V"));
                rows.add(val("Battery", "Cold cranking current", 420, 800, "A"));
                rows.add(val("Battery", "State of health", 65, 100, "%"));
                rows.add(val("Charging", "Charging voltage", 13.8, 14.8, "V"));
            }
            case "NL" -> {
                rows.add(val("Instrument", "Calibration before series", 93.8, 94.2, "dB"));
                rows.add(val("Ambient", "Background noise (max, 10 s)", 46, 60, "dB(A)"));
                rows.add(val("Exhaust outlet", "Highest reading", 74, 86, "dB(A)"));
                rows.add(val("Result", "Stationary noise (corrected)", 74, 86, "dB(A)"));
                rows.add(val("Horn (UN R28)", "Horn level at 7 m", 95, 106, "dB(A)"));
            }
            case "PT" -> {
                rows.add(val("Engine power", "Engine power (corrected)", 95, 108, "kW"));
                rows.add(val("Engine power", "Deviation from nominal", -6, 4, "%"));
                rows.add(val("Engine power", "Max. torque (corrected)", 200, 240, "Nm"));
                rows.add(val("Ambient / correction", "Correction factor", 0.98, 1.03, "factor"));
                rows.add(val("Speedometer (ECE R39)", "Indicated at 100 km/h", 102, 109, "km/h"));
            }
            case "TF" -> {
                rows.add(val("Exchange", "ATF exchanged (used out)", 10.5, 14.0, "l"));
                rows.add(val("Exchange", "Exchange rate", 88, 99, "%"));
                rows.add(val("Exchange", "ATF condition index (0 new … 100 burnt)", 6, 14, "index"));
                rows.add(val("Connection", "Max. line pressure", 1.8, 3.2, "bar"));
                rows.add(val("Level check", "Level deviation", -0.08, 0.08, "l"));
            }
            case "AC" -> {
                rows.add(val("Refrigerant identification", "Refrigerant purity", 98.5, 99.9, "%"));
                rows.add(val("Recovery", "Refrigerant recovered", 300, 650, "g"));
                rows.add(val("Recovery", "Used oil drained", 5, 25, "ml"));
                rows.add(val("Vacuum", "Final vacuum (absolute)", 0.8, 3.0, "mbar"));
                rows.add(val("Vacuum", "Vacuum hold test (4 min)", 0.5, 2.5, "mbar"));
                rows.add(val("Charge", "Refrigerant charged", 450, 650, "g"));
                rows.add(val("Performance test", "Vent outlet temperature", 3, 9, "°C"));
            }
            case "HL" -> {
                for (String s : new String[]{"Left headlamp", "Right headlamp"}) {
                    rows.add(adj(s + " · Low beam", "Cut-off vertical", -1.7, -0.7, "%"));
                    rows.add(adj(s + " · Low beam", "Kink horizontal", -0.5, 0.5, "%"));
                    rows.add(val(s + " · Low beam", "Luminous intensity 50R", 10, 50, "kcd"));
                    rows.add(val(s + " · High beam", "Centre vertical", -0.5, 0.5, "%"));
                    rows.add(val(s + " · High beam", "Centre horizontal", -1.0, 1.0, "%"));
                    rows.add(val(s + " · High beam", "Luminous intensity max", 20, 215, "kcd"));
                }
            }
            default -> {
                rows.add(val("Inspection", "Checkpoints passed", 40, 40, ""));
                rows.add(val("Inspection", "Defects found", 0, 0, ""));
            }
        }
        if (bad) badIndex = rnd.nextInt(rows.size());
        if (bad && did.startsWith("AWNTXDG")) badIndex = 2;
        boolean ok = true;
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            if (i == badIndex) {
                double min = parse(r[4]), max = parse(r[5]);
                double span = Math.max(Math.abs(max - min), Math.abs(max) * 0.2 + 0.1);
                double out = rnd.nextBoolean() || min == max ? max + span * (0.1 + rnd.nextDouble() * 0.4) : min - span * (0.1 + rnd.nextDouble() * 0.4);
                if (r[1].contains("fault codes")) out = 1 + rnd.nextInt(4);
                r[3] = fmt(out, r[6]);
                r[7] = "false";
                ok = false;
            }
            com.workshopnet.protocol.Measurements.add(x, r[0], r[1], r[2], r[3], r[4], r[5], r[6], !"false".equals(r[7]));
        }
        x.append("</MEASUREMENTS>");
        return new Meas(x.toString(), ok);
    }

    /** Value within limits (no adjustment). */
    private String[] val(String g, String n, double min, double max, String unit) {
        double v = min == max ? min : min + (max - min) * (0.15 + rnd.nextDouble() * 0.7);
        return new String[]{g, n, "", fmt(v, unit), fmt(min, unit), fmt(max, unit), unit, "true"};
    }

    /** Adjusted value: before often out of limits, after inside. */
    private String[] adj(String g, String n, double min, double max, String unit) {
        double after = min + (max - min) * (0.2 + rnd.nextDouble() * 0.6);
        double before = rnd.nextDouble() < 0.6 ? (rnd.nextBoolean() ? max + (max - min + 0.2) * rnd.nextDouble() : min - (max - min + 0.2) * rnd.nextDouble())
                : min + (max - min) * rnd.nextDouble();
        return new String[]{g, n, fmt(before, unit), fmt(after, unit), fmt(min, unit), fmt(max, unit), unit, "true"};
    }

    private static double parse(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    private static String fmt(double v, String unit) {
        if (Math.abs(v) < 0.005) v = 0;
        if (unit.equals("rpm") || unit.equals("A") || unit.equals("g") && Math.abs(v) >= 100 || unit.equals("ppm") || unit.equals("°C") || unit.equals("Nm") || unit.equals("kg")
                || unit.equals("%") && Math.abs(v) >= 10 || unit.equals("") && v == Math.rint(v)) return String.format(Locale.US, "%.0f", v);
        return String.format(Locale.US, "%.2f", v);
    }

    private static String stationModel(String st) {
        return switch (st) {
            case "ALIGN01" -> "Hofmann geoliner 650";
            case "BEISS01" -> "Beissbarth Q.Lign 360";
            case "BOSCH01" -> "Bosch FWA 4630";
            case "BRAKE01" -> "Bosch BD 7XX";
            case "EMISS01" -> "Bosch BEA 550";
            case "ATF01" -> "Generic Workshop-Net ATF Unit";
            case "NOISE01" -> "Generic Workshop-Net Noise Meter";
            case "TPMS01" -> "Generic Workshop-Net TPMS";
            case "COAT01" -> "Generic Workshop-Net Coating Gauge";
            case "VIS01" -> "Generic Workshop-Net Visual Inspection";
            case "DYNO01" -> "MAHA LPS 3000";
            case "DYNO02" -> "Generic Workshop-Net Dyno";
            case "DIAG01" -> "Bosch KTS 590";
            case "DIAG02" -> "Hella Gutmann mega macs X";
            case "DIAG03" -> "Beissbarth ICperform Diagnosis";
            case "BALANC01" -> "Hofmann geodyna 7600";
            case "BALANC02" -> "Beissbarth G.50 P";
            case "BALANC03" -> "Hunter SmartWeight Elite";
            case "HEAD01" -> "Hella Gutmann SEG V";
            case "TYRE01" -> "Hunter Revolution";
            case "AC01" -> "Bosch ACS 863";
            case "AC02" -> "Beissbarth ACSafe 10";
            case "AC03" -> "Waeco ASC 5500 G RPA";
            case "OIL01" -> "Graco Pulse Pro";
            case "BRAKE02" -> "Bosch BSA 4300";
            case "EMISS02" -> "MAHA MET 6.3";
            case "BRAKE03" -> "Beissbarth BD 4482";
            case "OIL02" -> "Samoa NEX·U·";
            case "HEAD02" -> "Beissbarth MLD 815";
            case "HEAD03" -> "Bosch HTD 815";
            case "SLIP01" -> "Beissbarth ST 600";
            case "SLIP02" -> "Bosch SDL 410";
            case "SUSP01" -> "Beissbarth SA 640";
            case "SUSP02" -> "Bosch SDL 430";
            case "SUSP03" -> "MAHA MSD 3000";
            default -> "Workshop bay " + st;
        };
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
