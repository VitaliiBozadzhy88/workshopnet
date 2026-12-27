package com.workshopnet.db;

import com.workshopnet.model.*;

import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Local SQLite database for caching orders, history, settings and the configured equipment.
 */
public class DatabaseManager {

    private static final String DB_PATH = "workshopnet_manager.db";
    private Connection connection;

    public void initialize() throws SQLException {
        connection = DriverManager.getConnection("jdbc:sqlite:" + DB_PATH);
        createTables();
        addColumnIfMissing("order_positions", "started_by", "TEXT");
        addColumnIfMissing("order_positions", "started_at", "TEXT");
        addColumnIfMissing("order_positions", "assigned_to", "TEXT");
        for (String c : new String[]{"serial", "firmware", "calibration_due", "installed"}) addColumnIfMissing("equipment", c, "TEXT");
        seedEquipment();
        seedOilStations();
        seedBrakeStations();
        seedEmissionStations();
        seedSuspensionStations();
        seedSideSlipStations();
        seedHeadlightStations();
        seedBalancerStations();
        seedDiagnosisStations();
        seedAcStations();
        seedAtfStation();
        seedDynoStations();
        seedNoiseStation();
        seedTpmsStation();
        seedBodyStations();
        seedEquipmentMeta();
    }

    private void createTables() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS orders (
                    order_no TEXT PRIMARY KEY,
                    brand_id TEXT,
                    country_code TEXT,
                    dealer TEXT,
                    order_type TEXT,
                    status TEXT,
                    date TEXT,
                    service_advisor TEXT,
                    customer_ref TEXT,
                    vehicle_ref TEXT,
                    license_plate TEXT,
                    owner_name TEXT,
                    vehicle_model TEXT,
                    gross_amount REAL DEFAULT 0,
                    tax_amount REAL DEFAULT 0,
                    wages_amount REAL DEFAULT 0,
                    material_amount REAL DEFAULT 0,
                    last_updated TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS order_positions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    order_no TEXT NOT NULL,
                    position_number INTEGER,
                    did TEXT,
                    service_type TEXT,
                    description TEXT,
                    status TEXT,
                    result TEXT,
                    started_by TEXT,
                    started_at TEXT,
                    assigned_to TEXT,
                    FOREIGN KEY (order_no) REFERENCES orders(order_no)
                )
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS settings (
                    key TEXT PRIMARY KEY,
                    value TEXT
                )
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS activity_log (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    timestamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    action TEXT,
                    order_no TEXT,
                    details TEXT
                )
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS equipment (
                    dloc TEXT PRIMARY KEY,
                    name TEXT,
                    bay TEXT,
                    did TEXT,
                    model TEXT,
                    ip TEXT,
                    port INTEGER DEFAULT 81,
                    sort INTEGER DEFAULT 0
                )
            """);
        }
    }

    private void addColumnIfMissing(String table, String column, String type) {
        try (Statement s = connection.createStatement();
             ResultSet rs = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) if (column.equalsIgnoreCase(rs.getString("name"))) return;
        } catch (SQLException e) {
            return;
        }
        try (Statement s = connection.createStatement()) {
            s.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
        } catch (SQLException ignored) {}
    }

    /** Default workshop layout: three wheel aligners (the station apps) and five other testers. */
    private void seedEquipment() throws SQLException {
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM equipment")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }
        saveEquipment(new EquipmentEntry("ALIGN01", "Bay 1 - Wheel Aligner", "Bay 1", "AWNTXWA000", "Hofmann geoliner 650", "192.168.1.10", 81));
        saveEquipment(new EquipmentEntry("BRAKE01", "Bay 2 - Brake Tester", "Bay 2", "AWNTXBR000", "Bosch BD 7XX", "192.168.1.11", 81));
        saveEquipment(new EquipmentEntry("EMISS01", "Bay 3 - Emission Analyzer", "Bay 3", "AWNTXEM000", "Bosch BEA 550", "192.168.1.12", 81));
        saveEquipment(new EquipmentEntry("DIAG01", "Bay 4 - Diagnostics", "Bay 4", "AWNTXDG000", "Bosch KTS 590", "192.168.1.13", 81));
        saveEquipment(new EquipmentEntry("BALANC01", "Bay 5 - Wheel Balancer", "Bay 5", "AWNTXWB000", "Hofmann geodyna 7600", "192.168.1.14", 81));
        saveEquipment(new EquipmentEntry("HEAD01", "Bay 6 - Headlight Tester", "Bay 6", "AWNTXHL000", "Hella Gutmann SEG V", "192.168.1.15", 81));
        saveEquipment(new EquipmentEntry("BEISS01", "Bay 7 - Wheel Aligner", "Bay 7", "AWNTXWA000", "Beissbarth Q.Lign 360", "192.168.1.17", 81));
        saveEquipment(new EquipmentEntry("BOSCH01", "Bay 8 - Wheel Aligner", "Bay 8", "AWNTXWA000", "Bosch FWA 4630", "192.168.1.18", 81));
    }

    /** Oil-management stations (Graco Pulse Pro, Samoa NEX·U·) — added once, also to existing databases. */
    private void seedOilStations() throws SQLException {
        if (getSetting("seed.oil_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("OIL01")) {
            saveEquipment(new EquipmentEntry("OIL01", "Bay 9 - Oil Management", "Bay 9", "AWNTXOM000", "Graco Pulse Pro", "192.168.1.19", 81));
        }
        if (!have.contains("OIL02")) {
            saveEquipment(new EquipmentEntry("OIL02", "Bay 10 - Oil Management", "Bay 10", "AWNTXOM000", "Samoa NEX·U·", "192.168.1.20", 81));
        }
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.oil_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    /** Roller brake testers Bosch BSA 4300 and Beissbarth BD 4482 — added once, also to existing databases. */
    private void seedBrakeStations() throws SQLException {
        if (getSetting("seed.brake_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("BRAKE02")) {
            saveEquipment(new EquipmentEntry("BRAKE02", "Bay 11 - Brake Tester", "Bay 11", "AWNTXBR000", "Bosch BSA 4300", "192.168.1.21", 81));
        }
        if (!have.contains("BRAKE03")) {
            saveEquipment(new EquipmentEntry("BRAKE03", "Bay 12 - Brake Tester", "Bay 12", "AWNTXBR000", "Beissbarth BD 4482", "192.168.1.22", 81));
        }
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.brake_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    /** Emission tester MAHA MET 6.3 next to the Bosch BEA 550 (EMISS01) — added once, also to existing databases. */
    private void seedEmissionStations() throws SQLException {
        if (getSetting("seed.emission_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("EMISS02")) {
            saveEquipment(new EquipmentEntry("EMISS02", "Bay 13 - Emission Tester", "Bay 13", "AWNTXEM000", "MAHA MET 6.3", "192.168.1.23", 81));
        }
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.emission_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedSuspensionStations() throws SQLException {
        if (getSetting("seed.suspension_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("SUSP01")) saveEquipment(new EquipmentEntry("SUSP01", "Bay 14 - Suspension Tester", "Bay 14", "AWNTXSP000", "Beissbarth SA 640", "192.168.1.24", 81));
        if (!have.contains("SUSP02")) saveEquipment(new EquipmentEntry("SUSP02", "Bay 15 - Suspension Tester", "Bay 15", "AWNTXSP000", "Bosch SDL 430", "192.168.1.25", 81));
        if (!have.contains("SUSP03")) saveEquipment(new EquipmentEntry("SUSP03", "Bay 16 - Axle Damping Tester", "Bay 16", "AWNTXSP000", "MAHA MSD 3000", "192.168.1.26", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.suspension_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedSideSlipStations() throws SQLException {
        if (getSetting("seed.sideslip_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("SLIP01")) saveEquipment(new EquipmentEntry("SLIP01", "Bay 17 - Side Slip Tester", "Bay 17", "AWNTXSS000", "Beissbarth ST 600", "192.168.1.27", 81));
        if (!have.contains("SLIP02")) saveEquipment(new EquipmentEntry("SLIP02", "Bay 18 - Side Slip Tester", "Bay 18", "AWNTXSS000", "Bosch SDL 410", "192.168.1.28", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.sideslip_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedHeadlightStations() throws SQLException {
        if (getSetting("seed.headlight_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("HEAD02")) saveEquipment(new EquipmentEntry("HEAD02", "Bay 19 - Headlight Tester", "Bay 19", "AWNTXHL000", "Beissbarth MLD 815", "192.168.1.29", 81));
        if (!have.contains("HEAD03")) saveEquipment(new EquipmentEntry("HEAD03", "Bay 20 - Headlight Tester", "Bay 20", "AWNTXHL000", "Bosch HTD 815", "192.168.1.30", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.headlight_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedBalancerStations() throws SQLException {
        if (getSetting("seed.balancer_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("BALANC02")) saveEquipment(new EquipmentEntry("BALANC02", "Bay 21 - Wheel Balancer", "Bay 21", "AWNTXWB000", "Beissbarth G.50 P", "192.168.1.31", 81));
        if (!have.contains("BALANC03")) saveEquipment(new EquipmentEntry("BALANC03", "Bay 22 - Wheel Balancer", "Bay 22", "AWNTXWB000", "Hunter SmartWeight Elite", "192.168.1.32", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.balancer_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedBodyStations() throws SQLException {
        if (getSetting("seed.body_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("COAT01")) saveEquipment(new EquipmentEntry("COAT01", "Bay 33 - Body / Paint check", "Bay 33", "AWNTXCT000", "Generic Workshop-Net Coating Gauge", "192.168.1.43", 81));
        if (!have.contains("VIS01")) saveEquipment(new EquipmentEntry("VIS01", "Bay 34 - Inspection lift", "Bay 34", "AWNTXVI000", "Generic Workshop-Net Visual Inspection", "192.168.1.44", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.body_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedTpmsStation() throws SQLException {
        if (getSetting("seed.tpms_station", null) != null) return;
        boolean have = listEquipment().stream().anyMatch(e -> "TPMS01".equals(e.dLoc()));
        if (!have) saveEquipment(new EquipmentEntry("TPMS01", "Bay 32 - Tyre / TPMS", "Bay 32", "AWNTXTP000", "Generic Workshop-Net TPMS", "192.168.1.42", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.tpms_station', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedNoiseStation() throws SQLException {
        if (getSetting("seed.noise_station", null) != null) return;
        boolean have = listEquipment().stream().anyMatch(e -> "NOISE01".equals(e.dLoc()));
        if (!have) saveEquipment(new EquipmentEntry("NOISE01", "Bay 31 - Noise Level", "Bay 31", "AWNTXNL000", "Generic Workshop-Net Noise Meter", "192.168.1.41", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.noise_station', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedDynoStations() throws SQLException {
        if (getSetting("seed.dyno_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("DYNO01")) saveEquipment(new EquipmentEntry("DYNO01", "Bay 29 - Power Test", "Bay 29", "AWNTXPT000", "MAHA LPS 3000", "192.168.1.39", 81));
        if (!have.contains("DYNO02")) saveEquipment(new EquipmentEntry("DYNO02", "Bay 30 - Power Test 4WD", "Bay 30", "AWNTXPT000", "Generic Workshop-Net Dyno", "192.168.1.40", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.dyno_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedAtfStation() throws SQLException {
        if (getSetting("seed.atf_station", null) != null) return;
        boolean have = listEquipment().stream().anyMatch(e -> e.dLoc().equals("ATF01"));
        if (!have) saveEquipment(new EquipmentEntry("ATF01", "Bay 28 - ATF Service", "Bay 28", "AWNTXTF000", "Generic Workshop-Net ATF Unit", "192.168.1.38", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.atf_station', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedAcStations() throws SQLException {
        if (getSetting("seed.ac_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("AC01")) saveEquipment(new EquipmentEntry("AC01", "Bay 25 - A/C Service", "Bay 25", "AWNTXAC000", "Bosch ACS 863", "192.168.1.35", 81));
        if (!have.contains("AC02")) saveEquipment(new EquipmentEntry("AC02", "Bay 26 - A/C Service", "Bay 26", "AWNTXAC000", "Beissbarth ACSafe 10", "192.168.1.36", 81));
        if (!have.contains("AC03")) saveEquipment(new EquipmentEntry("AC03", "Bay 27 - A/C Service", "Bay 27", "AWNTXAC000", "Waeco ASC 5500 G RPA", "192.168.1.37", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.ac_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    private void seedDiagnosisStations() throws SQLException {
        if (getSetting("seed.diagnosis_stations", null) != null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (EquipmentEntry e : listEquipment()) have.add(e.dLoc());
        if (!have.contains("DIAG02")) saveEquipment(new EquipmentEntry("DIAG02", "Bay 23 - Diagnostics", "Bay 23", "AWNTXDG000", "Hella Gutmann mega macs X", "192.168.1.33", 81));
        if (!have.contains("DIAG03")) saveEquipment(new EquipmentEntry("DIAG03", "Bay 24 - Diagnostics", "Bay 24", "AWNTXDG000", "Beissbarth ICperform Diagnosis", "192.168.1.34", 81));
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES ('seed.diagnosis_stations', '1')")) {
            ps.executeUpdate();
        }
    }

    /** Serial numbers, firmware and calibration dates of the demo equipment (only where still empty). */
    private void seedEquipmentMeta() throws SQLException {
        String[][] meta = {
                {"ALIGN01", "HG650-21-004417", "4.2.1", "2027-03-31", "2021-04-12"},
                {"BRAKE01", "BD7-19-88120", "3.11", "2027-01-31", "2019-09-02"},
                {"EMISS01", "BEA550-20-31877", "7.80", "2026-12-31", "2020-02-17"},
                {"DIAG01", "KTS590-22-55031", "ESI[tronic] 2026/4", "2027-06-30", "2022-06-01"},
                {"BALANC01", "GD7600-18-11092", "2.05", "2027-05-31", "2018-11-20"},
                {"HEAD01", "SEGV-21-77410", "1.9.3", "2027-02-28", "2021-08-30"},
                {"BEISS01", "QL360-23-60218", "5.4.0", "2027-06-30", "2023-03-06"},
                {"BOSCH01", "FWA4630-22-14473", "3.6.2", "2027-04-30", "2022-10-14"},
                {"OIL01", "PULSE-HUB-24-30917", "Hub 2.14 · Meter 1.9", "2027-09-30", "2024-05-21"},
                {"OIL02", "NEXU-UNET-23-08852", "U·net 4.3.1", "2027-08-31", "2023-11-08"},
                {"BRAKE02", "BSA4300-22-41730", "BSA SDL 7.3", "2027-03-31", "2022-02-14"},
                {"BRAKE03", "BD4482-24-10288", "ICperform 2.6", "2027-10-31", "2024-09-02"},
                {"EMISS02", "MET63-23-20571", "EUROSYSTEM 8.4", "2027-05-31", "2023-06-19"},
                {"SUSP01", "SA640-23-17406", "ICperform 2.6", "2027-07-31", "2023-08-28"},
                {"SUSP02", "SDL430-21-60394", "BSA SDL 7.3", "2027-02-28", "2021-11-15"},
                {"SUSP03", "MSD3000-24-03518", "EUROSYSTEM 8.4", "2027-11-30", "2024-03-11"},
                {"SLIP01", "ST600-23-17411", "ICperform 2.6", "2027-07-31", "2023-08-28"},
                {"SLIP02", "SDL410-21-60402", "BSA SDL 7.3", "2027-02-28", "2021-11-15"},
                {"HEAD02", "MLD815-24-22950", "MLD 3.4", "2027-09-30", "2024-06-17"},
                {"HEAD03", "HTD815-22-08763", "HTD 2.12", "2027-04-30", "2022-03-08"},
                {"BALANC02", "G50P-24-31207", "G.50 SW 1.8", "2027-08-31", "2024-04-22"},
                {"BALANC03", "SWE-23-77140", "WinBalance 12.4", "2027-06-30", "2023-09-11"},
                {"DIAG02", "MMX-24-40318", "mega macs X SW 72.0", "2027-10-31", "2024-10-07"},
                {"DIAG03", "ICPD-25-01942", "ICperform Diagnosis 2.6", "2027-12-31", "2025-02-03"},
                {"AC01", "ACS863-23-10457", "V 076.026.050", "2027-05-31", "2023-04-18"},
                {"AC02", "ACSF10-22-00871", "ACSafe 3.4", "2027-03-31", "2022-03-09"},
                {"AC03", "SN660033", "AS5k0047 / ldyf1701", "2027-09-30", "2024-05-27"},
                {"ATF01", "WN-ATF-24-0318", "SW 3.2.1 / DB 2026.11", "2027-08-31", "2024-08-12"},
                {"DYNO01", "LPS3000-21-04417", "LPS 3000 V 1.8.6", "2027-04-30", "2021-11-15"},
                {"DYNO02", "WN-DYN4-25-0012", "WN Dyno 2.4.0", "2027-10-31", "2025-03-03"},
                {"NOISE01", "WN-SLM1-24117", "SLM-1 FW 1.6.2 / class 1", "2027-03-12", "2024-03-12"},
                {"TPMS01", "WN-TP56-23-0811", "WN-TPMS 56 · DB 2026.11", "2027-06-30", "2023-06-14"},
                {"COAT01", "WN-CTG2-25-0344", "CTG-2 FW 2.1.0", "2027-02-28", "2025-02-20"},
                {"VIS01", "WN-VIS-TAB-0071", "WN Inspect 4.3 · checklist 2026.10", "2027-12-31", "2024-09-02"}};
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE equipment SET serial = ?, firmware = ?, calibration_due = ?, installed = ? WHERE dloc = ? AND serial IS NULL")) {
            for (String[] m : meta) {
                ps.setString(1, m[1]); ps.setString(2, m[2]); ps.setString(3, m[3]); ps.setString(4, m[4]); ps.setString(5, m[0]);
                ps.executeUpdate();
            }
        }
    }

    public List<EquipmentEntry> listEquipment() throws SQLException {
        List<EquipmentEntry> out = new ArrayList<>();
        try (Statement s = connection.createStatement();
             ResultSet rs = s.executeQuery("SELECT * FROM equipment ORDER BY sort, bay, dloc")) {
            while (rs.next()) {
                out.add(new EquipmentEntry(rs.getString("dloc"), rs.getString("name"), rs.getString("bay"),
                        rs.getString("did"), rs.getString("model"), rs.getString("ip"), rs.getInt("port"),
                        rs.getString("serial"), rs.getString("firmware"), rs.getString("calibration_due"), rs.getString("installed")));
            }
        }
        return out;
    }

    public void saveEquipment(EquipmentEntry e) throws SQLException {
        int sort = 0;
        try { sort = Integer.parseInt(e.bay().replaceAll("\\D", "")); } catch (Exception ignored) {}
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR REPLACE INTO equipment (dloc, name, bay, did, model, ip, port, sort, serial, firmware, calibration_due, installed) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, e.dLoc());
            ps.setString(2, e.name());
            ps.setString(3, e.bay());
            ps.setString(4, e.dId());
            ps.setString(5, e.model());
            ps.setString(6, e.ip());
            ps.setInt(7, e.port());
            ps.setInt(8, sort);
            ps.setString(9, e.serial());
            ps.setString(10, e.firmware());
            ps.setString(11, e.calibrationDue());
            ps.setString(12, e.installed());
            ps.executeUpdate();
        }
    }

    public void deleteEquipment(String dLoc) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM equipment WHERE dloc = ?")) {
            ps.setString(1, dLoc);
            ps.executeUpdate();
        }
    }

    /** Saves many orders in one transaction (local cache of the NETMAN list). */
    public synchronized void saveOrders(java.util.List<Order> orders) throws SQLException {
        boolean auto = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            for (Order o : orders) saveOrder(o);
            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(auto);
        }
    }

    public synchronized void saveOrder(Order order) throws SQLException {
        String sql = """
            INSERT OR REPLACE INTO orders
            (order_no, brand_id, country_code, dealer, order_type, status, date,
             service_advisor, customer_ref, vehicle_ref, license_plate, owner_name,
             vehicle_model, gross_amount, tax_amount, wages_amount, material_amount, last_updated)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, order.getOrderNo());
            ps.setString(2, order.getBrandId());
            ps.setString(3, order.getCountryCode());
            ps.setString(4, order.getDealer());
            ps.setString(5, order.getOrderType() != null ? order.getOrderType().getCode() : "N");
            ps.setString(6, order.getStatus() != null ? order.getStatus().getLabel() : "New");
            ps.setString(7, order.getDate() != null ? order.getDate().toString() : null);
            ps.setString(8, order.getServiceAdvisor());
            ps.setString(9, order.getCustomerRef());
            ps.setString(10, order.getVehicleRef());
            ps.setString(11, order.getLicensePlate());
            ps.setString(12, order.getOwnerName());
            ps.setString(13, order.getVehicleModel());
            OrderValue ov = order.getOrderValue();
            ps.setDouble(14, ov != null ? ov.getGrossAmount() : 0);
            ps.setDouble(15, ov != null ? ov.getTaxAmount() : 0);
            ps.setDouble(16, ov != null ? ov.getWagesAmount() : 0);
            ps.setDouble(17, ov != null ? ov.getMaterialAmount() : 0);
            ps.executeUpdate();
        }

        try (PreparedStatement del = connection.prepareStatement("DELETE FROM order_positions WHERE order_no = ?")) {
            del.setString(1, order.getOrderNo());
            del.executeUpdate();
        }

        String posSql = """
            INSERT INTO order_positions (order_no, position_number, did, service_type, description, status, result,
                                         started_by, started_at, assigned_to)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
        try (PreparedStatement ps = connection.prepareStatement(posSql)) {
            for (OrderPosition pos : order.getPositions()) {
                ps.setString(1, order.getOrderNo());
                ps.setInt(2, pos.getPositionNumber());
                ps.setString(3, pos.getDId());
                ps.setString(4, pos.getServiceType() != null ? pos.getServiceType().name() : null);
                ps.setString(5, pos.getDescription());
                ps.setString(6, pos.getStatus() != null ? pos.getStatus().getLabel() : null);
                ps.setString(7, pos.getResult());
                ps.setString(8, pos.getStartedBy());
                ps.setString(9, pos.getStartedAt());
                ps.setString(10, pos.getAssignedTo());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public List<Order> getAllOrders() throws SQLException {
        return query("SELECT * FROM orders ORDER BY date DESC, order_no DESC");
    }

    public List<Order> searchOrders(String query) throws SQLException {
        String sql = """
            SELECT * FROM orders
            WHERE order_no LIKE ? OR vehicle_ref LIKE ? OR license_plate LIKE ?
                  OR owner_name LIKE ? OR customer_ref LIKE ?
            ORDER BY date DESC
        """;
        List<Order> orders = new ArrayList<>();
        String pattern = "%" + query + "%";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 1; i <= 5; i++) ps.setString(i, pattern);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) orders.add(mapOrder(rs));
            }
        }
        for (Order order : orders) order.setPositions(getPositions(order.getOrderNo()));
        return orders;
    }

    public List<Order> getActiveOrders() throws SQLException {
        return query("SELECT * FROM orders WHERE status IN ('New', 'Active', 'Interrupted') ORDER BY date DESC");
    }

    private List<Order> query(String sql) throws SQLException {
        List<Order> orders = new ArrayList<>();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) orders.add(mapOrder(rs));
        }
        for (Order order : orders) order.setPositions(getPositions(order.getOrderNo()));
        return orders;
    }

    private List<OrderPosition> getPositions(String orderNo) throws SQLException {
        List<OrderPosition> positions = new ArrayList<>();
        String sql = "SELECT * FROM order_positions WHERE order_no = ? ORDER BY position_number";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, orderNo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    OrderPosition pos = new OrderPosition();
                    pos.setPositionNumber(rs.getInt("position_number"));
                    pos.setDId(rs.getString("did"));
                    String stName = rs.getString("service_type");
                    if (stName != null) {
                        try { pos.setServiceType(ServiceType.valueOf(stName)); } catch (Exception ignored) {}
                    }
                    pos.setDescription(rs.getString("description"));
                    pos.setStatus(OrderStatus.fromString(rs.getString("status")));
                    pos.setResult(rs.getString("result"));
                    pos.setStartedBy(rs.getString("started_by"));
                    pos.setStartedAt(rs.getString("started_at"));
                    pos.setAssignedTo(rs.getString("assigned_to"));
                    positions.add(pos);
                }
            }
        }
        return positions;
    }

    public void logActivity(String action, String orderNo, String details) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO activity_log (action, order_no, details) VALUES (?, ?, ?)")) {
            ps.setString(1, action);
            ps.setString(2, orderNo);
            ps.setString(3, details);
            ps.executeUpdate();
        }
    }

    public void saveSetting(String key, String value) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO settings (key, value) VALUES (?, ?)")) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        }
    }

    public String getSetting(String key, String defaultValue) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getString("value");
            }
        }
        return defaultValue;
    }

    private Order mapOrder(ResultSet rs) throws SQLException {
        Order order = new Order();
        order.setOrderNo(rs.getString("order_no"));
        order.setBrandId(rs.getString("brand_id"));
        order.setCountryCode(rs.getString("country_code"));
        order.setDealer(rs.getString("dealer"));
        order.setOrderType(OrderType.fromCode(rs.getString("order_type")));
        order.setStatus(OrderStatus.fromString(rs.getString("status")));
        String dateStr = rs.getString("date");
        if (dateStr != null) {
            try { order.setDate(LocalDate.parse(dateStr)); } catch (Exception ignored) {}
        }
        order.setServiceAdvisor(rs.getString("service_advisor"));
        order.setCustomerRef(rs.getString("customer_ref"));
        order.setVehicleRef(rs.getString("vehicle_ref"));
        order.setLicensePlate(rs.getString("license_plate"));
        order.setOwnerName(rs.getString("owner_name"));
        order.setVehicleModel(rs.getString("vehicle_model"));
        OrderValue ov = new OrderValue();
        ov.setGrossAmount(rs.getDouble("gross_amount"));
        ov.setTaxAmount(rs.getDouble("tax_amount"));
        ov.setWagesAmount(rs.getDouble("wages_amount"));
        ov.setMaterialAmount(rs.getDouble("material_amount"));
        order.setOrderValue(ov);
        return order;
    }

    public void close() {
        try {
            if (connection != null && !connection.isClosed()) connection.close();
        } catch (SQLException ignored) {}
    }
}
