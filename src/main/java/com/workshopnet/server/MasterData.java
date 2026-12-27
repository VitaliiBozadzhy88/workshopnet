package com.workshopnet.server;

import java.sql.*;

/**
 * Vehicle and customer master data kept by NETMAN for the DMS: full vehicle specification and
 * equipment (Ausstattung), customer contacts, ownership history and comments.
 * {@link #install(Connection)} creates the tables and fills the seven demo vehicles once.
 */
final class MasterData {

    private MasterData() { }

    static final String[] VEHICLE_COLUMNS = {
            "make", "variant", "body", "doors", "seats", "engine_code", "displacement", "power_kw", "fuel",
            "emission_class", "transmission", "drive", "color", "first_registration", "mileage",
            "tyres_front", "tyres_rear", "wheelbase", "curb_weight", "next_inspection", "equipment"};

    static void install(Connection c) throws SQLException {
        for (String col : VEHICLE_COLUMNS) addColumn(c, "vehicles", col, "TEXT");
        try (Statement s = c.createStatement()) {
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS customers (
                    customer_ref TEXT PRIMARY KEY,
                    name TEXT, type TEXT, company TEXT, contact_person TEXT,
                    phone TEXT, mobile TEXT, email TEXT,
                    street TEXT, zip TEXT, city TEXT, country TEXT,
                    since TEXT, preferred_contact TEXT, language TEXT,
                    marketing_consent TEXT, payment_terms TEXT, notes TEXT
                )
            """);
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS vehicle_owners (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    vin TEXT, owner_name TEXT, customer_ref TEXT,
                    from_date TEXT, to_date TEXT, mileage_at_purchase TEXT, note TEXT
                )
            """);
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS customer_comments (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts TEXT, customer_ref TEXT, vin TEXT, order_no TEXT, author TEXT, text TEXT
                )
            """);
            try (ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM customers")) {
                if (rs.next() && rs.getInt(1) > 0) return;
            }
        }
        seed(c);
    }

    private static void addColumn(Connection c, String table, String column, String type) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) if (column.equalsIgnoreCase(rs.getString("name"))) return;
        }
        try (Statement s = c.createStatement()) {
            s.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
        }
    }

    private static void vehicle(Connection c, String vin, String... v) throws SQLException {
        StringBuilder sql = new StringBuilder("UPDATE vehicles SET ");
        for (int i = 0; i < VEHICLE_COLUMNS.length; i++) sql.append(i > 0 ? ", " : "").append(VEHICLE_COLUMNS[i]).append(" = ?");
        sql.append(" WHERE vin = ?");
        try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < VEHICLE_COLUMNS.length; i++) ps.setString(i + 1, i < v.length ? v[i] : null);
            ps.setString(VEHICLE_COLUMNS.length + 1, vin);
            ps.executeUpdate();
        }
    }

    private static void customer(Connection c, String... v) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT OR REPLACE INTO customers (customer_ref, name, type, company, contact_person, phone, mobile, email,
                street, zip, city, country, since, preferred_contact, language, marketing_consent, payment_terms, notes)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")) {
            for (int i = 0; i < 18; i++) ps.setString(i + 1, i < v.length ? v[i] : null);
            ps.executeUpdate();
        }
    }

    private static void owner(Connection c, String vin, String name, String ref, String from, String to, String km, String note) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO vehicle_owners (vin, owner_name, customer_ref, from_date, to_date, mileage_at_purchase, note) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, vin); ps.setString(2, name); ps.setString(3, ref); ps.setString(4, from);
            ps.setString(5, to); ps.setString(6, km); ps.setString(7, note);
            ps.executeUpdate();
        }
    }

    private static void comment(Connection c, String ts, String ref, String vin, String order, String author, String text) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO customer_comments (ts, customer_ref, vin, order_no, author, text) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, ts); ps.setString(2, ref); ps.setString(3, vin); ps.setString(4, order);
            ps.setString(5, author); ps.setString(6, text);
            ps.executeUpdate();
        }
    }

    private static void seed(Connection c) throws SQLException {
        // make, variant, body, doors, seats, engine, displacement, kW, fuel, emission, transmission, drive, colour,
        // first registration, mileage, tyres front, tyres rear, wheelbase, curb weight, next inspection, equipment
        vehicle(c, "WVWZZ1J1ZWV041186", "Volkswagen", "Golf IV 1.6 Comfortline", "Hatchback", "5", "5", "AKL", "1595 cm³", "74",
                "Petrol", "Euro 4", "5-speed manual", "Front-wheel drive", "Reflex Silver Metallic (LA7W)", "1998-05-12", "186420",
                "195/65 R15 91H", "195/65 R15 91H", "2511 mm", "1205 kg", "2026-05",
                "ABS;Power steering;Climatic air conditioning;Central locking with remote;Electric windows front;Heated mirrors;"
                        + "Fog lights;15\" alloy wheels;Radio Gamma;Driver + passenger airbag;Isofix");
        vehicle(c, "WOPEL54_ZWV011283", "Opel", "Astra G 1.6 16V Elegance", "Hatchback", "5", "5", "Z16XE", "1598 cm³", "74",
                "Petrol", "Euro 4", "5-speed manual", "Front-wheel drive", "Saphirschwarz (Z20R)", "2002-03-18", "142910",
                "195/60 R15 88H", "195/60 R15 88H", "2606 mm", "1160 kg", "2026-09",
                "ABS;ESP;Air conditioning;Cruise control;Electric windows;Onboard computer;CD 30 radio;Roof rails;Front airbags");
        vehicle(c, "WRENZZJAZWV098765", "Renault", "Mégane Scénic 1.6 16V RXE", "MPV", "5", "5", "K4M 700", "1598 cm³", "79",
                "Petrol", "Euro 3", "5-speed manual", "Front-wheel drive", "Bleu Méditerranée (D47)", "2000-09-04", "201300",
                "195/65 R15 91H", "195/65 R15 91H", "2580 mm", "1290 kg", "2026-02",
                "ABS;Air conditioning;Electric windows;Underfloor storage;Roof bars;Radio cassette;Driver airbag");
        vehicle(c, "WMBZZW168WV097531", "Mercedes-Benz", "A 160 Avantgarde (W168)", "Hatchback", "5", "5", "M166.960", "1598 cm³", "75",
                "Petrol", "Euro 4", "5-speed automatic", "Front-wheel drive", "Brillantsilber (744)", "2001-07-23", "121780",
                "195/50 R16 84V", "195/50 R16 84V", "2423 mm", "1095 kg", "2026-04",
                "ABS;ESP;BAS;Climatronic;Lamellen-Schiebedach;Park assist rear;16\" alloy wheels;Audio 10 CD;Front + side airbags");
        vehicle(c, "WBMWZE65ZWV876543", "BMW", "745i (E65)", "Saloon", "4", "5", "N62B44", "4398 cm³", "245",
                "Petrol", "Euro 4", "6-speed automatic (Steptronic)", "Rear-wheel drive", "Carbonschwarz (416)", "2003-11-02", "168250",
                "245/50 R18 100W", "245/50 R18 100W", "2990 mm", "1945 kg", "2026-06",
                "Dynamic Drive;EDC damper control;Air suspension rear;iDrive navigation;Leather Nappa;Soft-close doors;"
                        + "Xenon headlights;PDC front/rear;HiFi system;Heated + ventilated seats;Comfort access");
        vehicle(c, "WF0MXXGBWMEJ51618", "Ford", "Galaxy 2.0 TDCi Titanium", "MPV", "5", "7", "UFWA", "1997 cm³", "103",
                "Diesel", "Euro 5", "6-speed PowerShift", "Front-wheel drive", "Panther Black (G6)", "2011-06-15", "98760",
                "225/50 R17 98V", "225/50 R17 98V", "2850 mm", "1835 kg", "2026-08",
                "ABS;ESP;Hill start assist;Dual-zone climate;Panoramic roof;Parking sensors;Keyless entry;Cruise control;"
                        + "Sony navigation;7 seats;Tow bar;DPF");
        vehicle(c, "WDD2130041A373161", "Mercedes-Benz", "E 220 d 4MATIC (W213) AMG Line", "Saloon", "4", "5", "OM654", "1950 cm³", "143",
                "Diesel", "Euro 6d-TEMP", "9G-TRONIC automatic", "All-wheel drive (4MATIC)", "Selenitgrau metallic (992)", "2019-02-27", "61340",
                "245/40 R19 98Y", "275/35 R19 100Y", "2939 mm", "1700 kg", "2027-02",
                "MBUX navigation;Widescreen cockpit;LED High Performance;Active Distance Assist DISTRONIC;Parking package 360°;"
                        + "AMG Line exterior;Ambient lighting;Keyless-Go;Heated seats;Burmester sound;Particle filter;OBFCM");

        customer(c, "10002", "Johann Maier", "Private", null, null, "+49 89 4511 2034", "+49 171 220 4471", "j.maier@example.de",
                "Leopoldstraße 112", "80802", "München", "DE", "2009-03-14", "Phone", "de", "Yes", "Cash / card",
                "Prefers appointments before 9:00; keeps winter tyres in the tyre hotel.");
        customer(c, "383008", "Friedrich Ackermann", "Private", null, null, "+49 30 812 7720", "+49 160 331 0912", "f.ackermann@example.de",
                "Kantstraße 45", "10625", "Berlin", "DE", "2014-10-02", "E-mail", "de", "No", "Invoice 14 days",
                "Asks for cost approval above 300 EUR.");
        customer(c, "5600", "Ingeborg Redlich", "Private", null, null, "+49 711 220 6610", "+49 152 778 4410", "i.redlich@example.de",
                "Königstraße 8", "70173", "Stuttgart", "DE", "2006-05-19", "SMS", "de", "Yes", "Cash / card",
                "Needs a courtesy car for every visit.");
        customer(c, "7800", "Computer Service Auer", "Company", "Computer Service Auer GmbH", "Florian Auer", "+49 89 315 4400", "+49 171 909 1200",
                "fuhrpark@cs-auer.example.de", "Gewerbestraße 21", "85748", "Garching", "DE", "2012-01-09", "E-mail", "de", "Yes",
                "Invoice 30 days, fleet contract FC-118", "Fleet of 6 vehicles; all invoices to the fleet manager.");
        customer(c, "9100", "Xaver Rubenbaur", "Private", null, null, "+49 8031 22 914", "+49 175 410 8820", "x.rubenbaur@example.de",
                "Max-Josefs-Platz 3", "83022", "Rosenheim", "DE", "2017-07-01", "Phone", "de", "No", "Card",
                "Vehicle is a collector car — test drives only with the owner's consent.");
        customer(c, "12300", "Erika Mustermann", "Private", null, null, "+49 221 334 9900", "+49 157 991 2030", "erika.mustermann@example.de",
                "Hohe Straße 77", "50667", "Köln", "DE", "2011-06-20", "E-mail", "de", "Yes", "Invoice 14 days",
                "Family car, 7 seats — check child seat Isofix mounts at every service.");
        customer(c, "5803", "Max Mustermann", "Private", null, null, "+49 6221 600 100", "+49 170 600 1000", "max.mustermann@example.de",
                "Hauptstraße 1", "69117", "Heidelberg", "DE", "2019-02-27", "App", "de", "Yes", "Card",
                "Leasing vehicle (Mercedes-Benz Bank) — warranty work goes via the manufacturer.");

        owner(c, "WVWZZ1J1ZWV041186", "Autohaus Süd (dealer stock)", null, "1998-05-12", "1998-05-20", "12", "New vehicle");
        owner(c, "WVWZZ1J1ZWV041186", "Theresa Huber", null, "1998-05-20", "2009-03-01", "35", "First owner");
        owner(c, "WVWZZ1J1ZWV041186", "Johann Maier", "10002", "2009-03-14", null, "112400", "Bought used");
        owner(c, "WOPEL54_ZWV011283", "Opel Leasing GmbH", null, "2002-03-18", "2005-03-18", "10", "Leasing");
        owner(c, "WOPEL54_ZWV011283", "Friedrich Ackermann", "383008", "2014-10-02", null, "96500", null);
        owner(c, "WRENZZJAZWV098765", "Ingeborg Redlich", "5600", "2006-05-19", null, "88000", null);
        owner(c, "WMBZZW168WV097531", "Computer Service Auer GmbH", "7800", "2012-01-09", null, "64300", "Fleet vehicle 4/6");
        owner(c, "WBMWZE65ZWV876543", "BMW AG (company car)", null, "2003-11-02", "2006-12-01", "10", null);
        owner(c, "WBMWZE65ZWV876543", "Dr. Kurt Lindner", null, "2006-12-15", "2017-06-20", "98500", null);
        owner(c, "WBMWZE65ZWV876543", "Xaver Rubenbaur", "9100", "2017-07-01", null, "151200", "Collector");
        owner(c, "WF0MXXGBWMEJ51618", "Erika Mustermann", "12300", "2011-06-20", null, "15", "New vehicle");
        owner(c, "WDD2130041A373161", "Mercedes-Benz Bank AG (lessor)", null, "2019-02-27", null, "10", "Leasing contract MBB-77120");
        owner(c, "WDD2130041A373161", "Max Mustermann", "5803", "2019-02-27", null, "10", "Lessee / driver");

        comment(c, "2024-11-04 08:12", "10002", "WVWZZ1J1ZWV041186", null, "LG", "Winter tyres 195/65 R15 stored, rack B-14.");
        comment(c, "2025-10-21 16:40", "10002", "WVWZZ1J1ZWV041186", "20210101", "LG", "Customer reports pulling to the right at 100 km/h — check alignment.");
        comment(c, "2025-03-02 10:05", "383008", "WOPEL54_ZWV011283", null, "AP", "Approved brake job by phone, max. 450 EUR.");
        comment(c, "2025-06-12 09:30", "7800", "WMBZZW168WV097531", null, "FS", "Fleet manager wants photos of every replaced part.");
        comment(c, "2025-09-18 14:15", "9100", "WBMWZE65ZWV876543", null, "KW", "Air suspension rear leaks slowly — offer sent.");
        comment(c, "2025-12-01 11:00", "12300", "WF0MXXGBWMEJ51618", null, "DP", "DPF warning reported once on the motorway.");
        comment(c, "2026-01-15 13:20", "5803", "WDD2130041A373161", "20220308", "FS", "OBFCM read-out required by the leasing company.");
    }
}
