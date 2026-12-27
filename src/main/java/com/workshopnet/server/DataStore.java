package com.workshopnet.server;

import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.logging.Logger;

/**
 * Data store for the Network Manager.
 * Manages orders, vehicles, test results, identification data and the event stream.
 * Uses SQLite for persistence (replaces NETMAN's in-memory + file storage).
 *
 * Work positions are taken into work with {@link #claimPosition}: the first station wins,
 * every later station gets the DLoc of the winner back. Each change is written to the
 * {@code events} table, which DMS and stations read with GetEvents.
 */
public class DataStore {

    private static final Logger LOG = Logger.getLogger(DataStore.class.getName());
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Connection conn;
    private final Object eventLock = new Object();
    private volatile long lastEventSeq;

    /** Outcome of a claim: taken = true when the caller now owns the position. */
    public record ClaimResult(boolean taken, String startedBy, String status, String dId) {}

    public void initialize() {
        try {
            conn = DriverManager.getConnection("jdbc:sqlite:netman_data.db");
            createSchema();
            migrate();
            seedDemoData();
            MasterData.install(conn);
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE INDEX IF NOT EXISTS ix_comments ON customer_comments(vin, customer_ref)");
                st.executeUpdate("CREATE INDEX IF NOT EXISTS ix_owners ON vehicle_owners(vin)");
            }
            HistorySeed.install(conn);
            conn.setAutoCommit(false);
            try {
                repairPositions();
                repairMeasurements();
                for (Map<String, String> o : query("SELECT order_no FROM orders WHERE status <> 'Closed' OR order_no NOT LIKE '26%'")) {
                    recomputeOrderStatus(o.get("order_no"));
                }
                conn.commit();
            } finally {
                conn.setAutoCommit(true);
            }
            lastEventSeq = queryLong("SELECT COALESCE(MAX(seq), 0) FROM events");
            LOG.info("DataStore initialized with " + getOrderCount() + " orders");
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize NETMAN DataStore", e);
        }
    }

    private void createSchema() throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS orders (
                    order_no TEXT PRIMARY KEY,
                    oid TEXT,
                    brand_id TEXT DEFAULT 'V',
                    country_code TEXT DEFAULT 'DEU',
                    dealer TEXT DEFAULT '47111',
                    region TEXT DEFAULT ' ',
                    order_type_code TEXT DEFAULT 'N',
                    order_type_action TEXT DEFAULT 'Normal',
                    order_type_type TEXT DEFAULT 'Normal',
                    status TEXT DEFAULT 'New',
                    date TEXT,
                    service_advisor TEXT,
                    customer_ref TEXT,
                    vehicle_ref TEXT,
                    license_plate TEXT,
                    owner_name TEXT,
                    vehicle_model TEXT,
                    type_key TEXT,
                    emission_code TEXT,
                    kba_code TEXT,
                    gross_amount REAL DEFAULT 0,
                    currency TEXT DEFAULT 'EUR',
                    tax_amount REAL DEFAULT 0,
                    tax_code TEXT DEFAULT '19.00',
                    wages_amount REAL DEFAULT 0,
                    material_amount REAL DEFAULT 0,
                    agency_goods_amount REAL DEFAULT 0,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS order_positions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    order_no TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    did TEXT,
                    description TEXT,
                    status TEXT DEFAULT 'New',
                    result TEXT,
                    result_code INTEGER DEFAULT 0,
                    started_by TEXT,
                    started_at TIMESTAMP,
                    finished_at TIMESTAMP,
                    assigned_to TEXT,
                    FOREIGN KEY (order_no) REFERENCES orders(order_no),
                    UNIQUE(order_no, position)
                )
            """);

            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS vehicles (
                    vin TEXT PRIMARY KEY,
                    license_plate TEXT,
                    brand_id TEXT,
                    country_code TEXT,
                    dealer TEXT,
                    owner_name TEXT,
                    model TEXT,
                    type_key TEXT,
                    emission_code TEXT,
                    kba_code TEXT,
                    engine_nominal_speed INTEGER,
                    year_of_manufacture INTEGER,
                    origin TEXT DEFAULT 'DMS'
                )
            """);

            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS test_results (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    order_no TEXT,
                    position INTEGER,
                    did TEXT,
                    dloc_sender TEXT,
                    result TEXT,
                    result_flag TEXT,
                    xml_data TEXT,
                    received_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY (order_no) REFERENCES orders(order_no)
                )
            """);

            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS netman_keys (
                    key_name TEXT PRIMARY KEY,
                    key_data TEXT,
                    key_type TEXT,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS events (
                    seq INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts TEXT,
                    type TEXT,
                    order_no TEXT,
                    position INTEGER,
                    did TEXT,
                    dloc TEXT,
                    details TEXT
                )
            """);
        }
    }

    /** Adds columns introduced after the first release to existing databases. */
    private void migrate() {
        addColumnIfMissing("order_positions", "assigned_to", "TEXT");
        addColumnIfMissing("order_positions", "started_by", "TEXT");
        addColumnIfMissing("order_positions", "started_at", "TIMESTAMP");
        addColumnIfMissing("order_positions", "finished_at", "TIMESTAMP");
        addColumnIfMissing("test_results", "technician", "TEXT");
        addColumnIfMissing("test_results", "n_values", "INTEGER");
        addColumnIfMissing("test_results", "n_bad", "INTEGER");
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("CREATE INDEX IF NOT EXISTS ix_pos_order ON order_positions(order_no)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS ix_res_order ON test_results(order_no, position)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS ix_evt_order ON events(order_no)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS ix_orders_vin ON orders(vehicle_ref)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS ix_orders_cust ON orders(customer_ref)");
        } catch (SQLException e) {
            LOG.warning("Index creation: " + e.getMessage());
        }
    }

    private void addColumnIfMissing(String table, String column, String type) {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) if (column.equalsIgnoreCase(rs.getString("name"))) return;
        } catch (SQLException e) {
            return;
        }
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
        } catch (SQLException e) {
            LOG.warning("Migration " + table + "." + column + " failed: " + e.getMessage());
        }
    }

    /**
     * Seed demo data matching OrderSim's 7 test orders.
     */
    private void seedDemoData() throws SQLException {
        if (getOrderCount() > 0) return; // Already seeded

        LOG.info("Seeding demo data (7 OrderSim orders)...");

        // Vehicles
        insertVehicle("WVWZZ1J1ZWV041186", "AA BB 1111", "V", "Johann Maier", "VW Golf", "1J1", "030", "0603 419");
        insertVehicle("WOPEL54_ZWV011283", "BB AG 8765", "V", "Friedrich Ackermann", "Opel Astra", "5678", "000", "0035 315");
        insertVehicle("WRENZZJAZWV098765", "TU RZ 4532", "V", "Ingeborg Redlich", "Renault Megane S.", "FA0", "020", "3004 581");
        insertVehicle("WMBZZW168WV097531", "S HZ 876", "V", "Computer Service Auer", "MB A Klasse", "W168", "050", "0710 360");
        insertVehicle("WBMWZE65ZWV876543", "M X 999", "V", "Xaver Rubenbaur", "BMW 7", "E65", "040", "0005 724");
        insertVehicle("WF0MXXGBWMEJ51618", "ES AX 5345", "V", "Erika Mustermann", "Ford Galaxy", "WA6", "070", "8566 ATH");
        insertVehicle("WDD2130041A373161", "TE ST 1234", "V", "Max Mustermann", "Mercedes-Benz", "", "100", "1313 FDI");

        // Orders (matching OrderSim)
        insertOrder("20210101", "V", "47111", "N", "Active", "2021-01-01", "LG",
                "10002", "WVWZZ1J1ZWV041186", "AA BB 1111", "Johann Maier", "VW Golf",
                442.53, 58.04, 227.08, 78.41, 79.00);
        insertOrder("20210102", "V", "47111", "N", "Active", "2021-01-02", "AP",
                "383008", "WOPEL54_ZWV011283", "BB AG 8765", "Friedrich Ackermann", "Opel Astra",
                320.00, 42.00, 180.00, 56.00, 0);
        insertOrder("20210103", "V", "47111", "N", "Active", "2021-01-03", "MR",
                "5600", "WRENZZJAZWV098765", "TU RZ 4532", "Ingeborg Redlich", "Renault Megane S.",
                156.13, 23.02, 163.62, 5.46, 0);
        insertOrder("20210104", "V", "47111", "N", "Active", "2021-01-04", "FS",
                "7800", "WMBZZW168WV097531", "S HZ 876", "Computer Service Auer", "MB A Klasse",
                580.00, 76.00, 310.00, 120.00, 0);
        insertOrder("20210105", "V", "47111", "N", "Active", "2021-01-05", "KW",
                "9100", "WBMWZE65ZWV876543", "M X 999", "Xaver Rubenbaur", "BMW 7",
                290.00, 38.00, 150.00, 64.00, 0);
        insertOrder("20210106", "V", "47111", "N", "Active", "2021-01-06", "DP",
                "12300", "WF0MXXGBWMEJ51618", "ES AX 5345", "Erika Mustermann", "Ford Galaxy",
                410.00, 54.00, 220.00, 95.00, 0);
        insertOrder("20220308", "V", "47111", "N", "New", "2022-03-08", "FS",
                "5803", "WDD2130041A373161", "TE ST 1234", "Max Mustermann", "Mercedes-Benz",
                0, 0, 0, 0, 0);

        insertPosition("20210101", 10, "AWNTXEM030", "Emission - GKAT");
        insertPosition("20210101", 20, "AWNTXBR000", "Brake Test");
        insertPosition("20210101", 30, "AWNTXSS000", "Side Slip Test");
        insertPosition("20210101", 40, "AWNTXSP000", "Suspension Test");
        insertPosition("20210101", 50, "AWNTXOM011", "Oil Change");
        insertPosition("20210101", 60, "AWNTXWA000", "Wheel Alignment");
        insertPosition("20210101", 70, "AWNTXTI000", "Tyre Inspection");
        insertPosition("20210101", 80, "AWNTXWB000", "Wheel Balancing");
        insertPosition("20210101", 120, "AWNTXBF000", "Brake Fluid");
        insertPosition("20210101", 130, "AWNTXEL000", "Electrical Measurement");
        insertPosition("20210101", 110, "AWNTXTF000", "ATF");
        insertPosition("20210101", 170, "AWNTXAC000", "AC Service");
        insertPosition("20210101", 180, "AWNTXPT000", "Power Test");
        insertPosition("20210101", 220, "AWNTXNL000", "Noise Level");
        insertPosition("20210101", 200, "AWNTXTP000", "Tyre Pressure");
        insertPosition("20210101", 250, "AWNTXVI000", "Visual Inspection");

        insertPosition("20210102", 10, "AWNTXEM000", "Emission - Generic");
        insertPosition("20210102", 20, "AWNTXBR000", "Brake Test");
        insertPosition("20210102", 40, "AWNTXSP000", "Suspension Test");
        insertPosition("20210102", 50, "AWNTXOM012", "Oil Change");
        insertPosition("20210102", 140, "AWNTXDG000", "Diagnosis");
        insertPosition("20210102", 180, "AWNTXPT000", "Power Test");

        insertPosition("20210103", 10, "AWNTXEM020", "Emission - UKAT");
        insertPosition("20210103", 20, "AWNTXBR000", "Brake Test");
        insertPosition("20210103", 30, "AWNTXSS000", "Side Slip Test");
        insertPosition("20210103", 40, "AWNTXSP000", "Suspension Test");
        insertPosition("20210103", 50, "AWNTXOM013", "Oil Change");
        insertPosition("20210103", 150, "AWNTXCM000", "Car Measuring");
        insertPosition("20210103", 110, "AWNTXTF000", "ATF");
        insertPosition("20210103", 160, "AWNTXPD000", "Play Detection");
        insertPosition("20210103", 230, "AWNTXCT000", "Coating Thickness");
        insertPosition("20210103", 250, "AWNTXVI000", "Visual Inspection");

        insertPosition("20210104", 10, "AWNTXEM050", "Emission - Diesel");
        insertPosition("20210104", 20, "AWNTXBR000", "Brake Test");
        insertPosition("20210104", 60, "AWNTXWA000", "Wheel Alignment");
        insertPosition("20210104", 70, "AWNTXTI000", "Tyre Inspection");
        insertPosition("20210104", 80, "AWNTXWB000", "Wheel Balancing");
        insertPosition("20210104", 90, "AWNTXML000", "Tyre Change");
        insertPosition("20210104", 170, "AWNTXAC000", "AC Service");
        insertPosition("20210104", 240, "AWNTXHL000", "Headlight Test");
        insertPosition("20210104", 180, "AWNTXPT000", "Power Test");
        insertPosition("20210104", 250, "AWNTXVI000", "Visual Inspection");
        insertPosition("20210104", 220, "AWNTXNL000", "Noise Level");

        insertPosition("20210105", 10, "AWNTXEM040", "Emission - Otto OBD");
        insertPosition("20210105", 70, "AWNTXTI000", "Tyre Inspection");
        insertPosition("20210105", 80, "AWNTXWB000", "Wheel Balancing");
        insertPosition("20210105", 90, "AWNTXML000", "Tyre Change");
        insertPosition("20210105", 110, "AWNTXTF000", "ATF");
        insertPosition("20210105", 120, "AWNTXBF000", "Brake Fluid");
        insertPosition("20210105", 200, "AWNTXTP000", "Tyre Pressure");
        insertPosition("20210105", 230, "AWNTXCT000", "Coating Thickness");
        insertPosition("20210105", 220, "AWNTXNL000", "Noise Level");

        insertPosition("20210106", 10, "AWNTXEM070", "Emission - Diesel OBD");
        insertPosition("20210106", 120, "AWNTXBF000", "Brake Fluid");
        insertPosition("20210106", 140, "AWNTXDG000", "Diagnosis");
        insertPosition("20210106", 170, "AWNTXAC000", "AC Service");
        insertPosition("20210106", 190, "AWNTXMT000", "Motor Test");
        insertPosition("20210106", 220, "AWNTXNL000", "Noise Level");
        insertPosition("20210106", 200, "AWNTXTP000", "Tyre Pressure");
        insertPosition("20210106", 180, "AWNTXPT000", "Power Test");

        insertPosition("20220308", 10, "AWNTXEM100", "Emission - Diesel Particle");
        insertPosition("20220308", 250, "AWNTXVI000", "Visual Inspection");
        insertPosition("20220308", 230, "AWNTXCT000", "Coating Thickness");
        insertPosition("20220308", 180, "AWNTXPT000", "Power Test");
        insertPosition("20220308", 220, "AWNTXNL000", "Noise Level");
        insertPosition("20220308", 200, "AWNTXTP000", "Tyre Pressure");
        insertPosition("20220308", 260, "AWNTXTO000", "Toe In/Out");
        insertPosition("20220308", 270, "AWNTXFM000", "OBFCM");

        LOG.info("Demo data seeded: 7 orders with positions");
    }

    // === Query Methods ===

    public synchronized List<Map<String, String>> listOrders(String countryCode, String brandId, String dealer) throws SQLException {
        return listOrders(countryCode, dealer, false);
    }

    public synchronized List<Map<String, String>> listOrders(String countryCode, String dealer, boolean openOnly) throws SQLException {
        String sql = "SELECT * FROM orders WHERE country_code = ? AND dealer = ?"
                + (openOnly ? " AND (status NOT IN ('Closed', 'Finished', 'Cancelled') OR updated_at >= datetime('now', '-2 days'))" : "")
                + " ORDER BY date DESC";
        List<Map<String, String>> results = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, countryCode);
            ps.setString(2, dealer);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) results.add(rowToMap(rs));
            }
        }
        return results;
    }

    private List<Map<String, String>> listAllOrderNos() throws SQLException {
        List<Map<String, String>> out = new ArrayList<>();
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("SELECT order_no FROM orders")) {
            while (rs.next()) out.add(rowToMap(rs));
        }
        return out;
    }

    public synchronized Map<String, String> getOrder(String orderNo) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM orders WHERE order_no = ?")) {
            ps.setString(1, orderNo);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rowToMap(rs);
            }
        }
        return null;
    }

    public synchronized List<Map<String, String>> getOrderPositions(String orderNo) throws SQLException {
        List<Map<String, String>> results = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM order_positions WHERE order_no = ? ORDER BY position")) {
            ps.setString(1, orderNo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) results.add(rowToMap(rs));
            }
        }
        return results;
    }

    public synchronized Map<String, String> getPosition(String orderNo, int position) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM order_positions WHERE order_no = ? AND position = ?")) {
            ps.setString(1, orderNo);
            ps.setInt(2, position);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rowToMap(rs);
            }
        }
        return null;
    }

    /** Positions currently in work (status Active). */
    public synchronized List<Map<String, String>> activePositions() throws SQLException {
        List<Map<String, String>> results = new ArrayList<>();
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("SELECT * FROM order_positions WHERE status = 'Active' ORDER BY started_at")) {
            while (rs.next()) results.add(rowToMap(rs));
        }
        return results;
    }

    // === Master data (vehicle, customer, ownership, comments) ===

    public synchronized Map<String, String> getCustomer(String customerRef) throws SQLException {
        if (customerRef == null) return null;
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM customers WHERE customer_ref = ?")) {
            ps.setString(1, customerRef);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rowToMap(rs);
            }
        }
        return null;
    }

    public synchronized List<Map<String, String>> query(String sql, String... args) throws SQLException {
        List<Map<String, String>> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setString(i + 1, args[i]);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rowToMap(rs));
            }
        }
        return out;
    }

    public synchronized void addComment(String customerRef, String vin, String orderNo, String author, String text) throws SQLException {
        if (orderNo != null && (customerRef == null || customerRef.isBlank() || vin == null || vin.isBlank())) {
            for (Map<String, String> o : query("SELECT customer_ref, vehicle_ref AS vin FROM orders WHERE order_no = ?", orderNo)) {
                if (customerRef == null || customerRef.isBlank()) customerRef = o.get("customer_ref");
                if (vin == null || vin.isBlank()) vin = o.get("vin");
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO customer_comments (ts, customer_ref, vin, order_no, author, text) VALUES (datetime('now','localtime'), ?, ?, ?, ?, ?)")) {
            ps.setString(1, customerRef);
            ps.setString(2, vin);
            ps.setString(3, orderNo);
            ps.setString(4, author);
            ps.setString(5, text);
            ps.executeUpdate();
        }
    }

    /** Creates vehicle / customer rows for orders that bring a new VIN or customer reference. */
    public synchronized void ensureMasterData(String vin, String plate, String owner, String model, String customerRef) throws SQLException {
        if (vin != null && !vin.isBlank()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR IGNORE INTO vehicles (vin, license_plate, owner_name, model, country_code, dealer, origin) VALUES (?, ?, ?, ?, 'DEU', '47111', 'DMS')")) {
                ps.setString(1, vin);
                ps.setString(2, plate);
                ps.setString(3, owner);
                ps.setString(4, model);
                ps.executeUpdate();
            }
        }
        if (customerRef != null && !customerRef.isBlank()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR IGNORE INTO customers (customer_ref, name, type, since) VALUES (?, ?, 'Private', date('now','localtime'))")) {
                ps.setString(1, customerRef);
                ps.setString(2, owner);
                ps.executeUpdate();
            }
        }
    }

    public synchronized Map<String, String> getVehicle(String vin) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM vehicles WHERE vin = ?")) {
            ps.setString(1, vin);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rowToMap(rs);
            }
        }
        return null;
    }

    public synchronized List<Map<String, String>> searchByPlate(String plate) throws SQLException {
        List<Map<String, String>> results = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM orders WHERE license_plate LIKE ? ORDER BY date DESC")) {
            ps.setString(1, "%" + plate + "%");
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) results.add(rowToMap(rs));
            }
        }
        return results;
    }

    public synchronized List<Map<String, String>> searchOrders(String query) throws SQLException {
        List<Map<String, String>> results = new ArrayList<>();
        String sql = """
            SELECT * FROM orders WHERE order_no LIKE ? OR vehicle_ref LIKE ?
            OR license_plate LIKE ? OR owner_name LIKE ? OR customer_ref LIKE ?
            ORDER BY updated_at DESC
        """;
        String pattern = "%" + query + "%";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 1; i <= 5; i++) ps.setString(i, pattern);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) results.add(rowToMap(rs));
            }
        }
        return results;
    }

    /** Results without the measurement payload (for lists). */
    public synchronized List<Map<String, String>> listTestResultsLight(int limit) throws SQLException {
        return query("SELECT id, order_no, position, did, dloc_sender, result, received_at, technician, n_values, n_bad "
                + "FROM test_results ORDER BY id DESC LIMIT " + Math.max(1, limit));
    }

    public synchronized List<Map<String, String>> listTestResults(int limit) throws SQLException {
        List<Map<String, String>> results = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM test_results ORDER BY id DESC LIMIT ?")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) results.add(rowToMap(rs));
            }
        }
        return results;
    }

    // === Insert / Update Methods ===

    public synchronized void insertOrder(String orderNo, String brandId, String dealer,
                            String typeCode, String status, String date, String advisor,
                            String custRef, String vin, String plate, String owner, String model,
                            double gross, double tax, double wages, double material, double agency) throws SQLException {
        String sql = """
            INSERT OR REPLACE INTO orders
            (order_no, brand_id, country_code, dealer, order_type_code, status, date,
             service_advisor, customer_ref, vehicle_ref, license_plate, owner_name, vehicle_model,
             gross_amount, tax_amount, wages_amount, material_amount, agency_goods_amount, updated_at)
            VALUES (?, ?, 'DEU', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
        """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, orderNo);
            ps.setString(2, brandId);
            ps.setString(3, dealer);
            ps.setString(4, typeCode);
            ps.setString(5, status);
            ps.setString(6, date);
            ps.setString(7, advisor);
            ps.setString(8, custRef);
            ps.setString(9, vin);
            ps.setString(10, plate);
            ps.setString(11, owner);
            ps.setString(12, model);
            ps.setDouble(13, gross);
            ps.setDouble(14, tax);
            ps.setDouble(15, wages);
            ps.setDouble(16, material);
            ps.setDouble(17, agency);
            ps.executeUpdate();
        }
    }

    public synchronized void insertPosition(String orderNo, int position, String dId, String description) throws SQLException {
        String sql = "INSERT OR REPLACE INTO order_positions (order_no, position, did, description) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, orderNo);
            ps.setInt(2, position);
            ps.setString(3, dId);
            ps.setString(4, description);
            ps.executeUpdate();
        }
    }

    public synchronized void updatePositionStatus(String orderNo, int position, String status) throws SQLException {
        String extra = isDone(status)
                ? ", finished_at = COALESCE(finished_at, datetime('now','localtime')), started_at = COALESCE(started_at, datetime('now','localtime'))"
                : "";
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE order_positions SET status = ?" + extra + " WHERE order_no = ? AND position = ?")) {
            ps.setString(1, status);
            ps.setString(2, orderNo);
            ps.setInt(3, position);
            ps.executeUpdate();
        }
        recomputeOrderStatus(orderNo);
    }

    public synchronized void updateOrderStatus(String orderNo, String status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE orders SET status = ?, updated_at = CURRENT_TIMESTAMP WHERE order_no = ?")) {
            ps.setString(1, status);
            ps.setString(2, orderNo);
            ps.executeUpdate();
        }
    }

    /**
     * Takes a position into work for {@code dLoc}. Atomic: the first station wins; a station that
     * already owns the position may claim it again (resume).
     */
    public synchronized ClaimResult claimPosition(String orderNo, int position, String dLoc) throws SQLException {
        Map<String, String> p = getPosition(orderNo, position);
        if (p == null) return new ClaimResult(false, null, "Missing", null);
        String status = p.getOrDefault("status", "New");
        String owner = p.get("started_by");
        String dId = p.get("did");
        boolean ownedByOther = "Active".equalsIgnoreCase(status) && owner != null && !owner.isBlank()
                && !owner.equalsIgnoreCase(dLoc);
        if (ownedByOther || isDone(status) || "Cancelled".equalsIgnoreCase(status)) {
            return new ClaimResult(false, owner, status, dId);
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE order_positions SET status = 'Active', started_by = ?, started_at = datetime('now','localtime'),
                finished_at = NULL WHERE order_no = ? AND position = ?""")) {
            ps.setString(1, dLoc);
            ps.setString(2, orderNo);
            ps.setInt(3, position);
            ps.executeUpdate();
        }
        recomputeOrderStatus(orderNo);
        return new ClaimResult(true, dLoc, "Active", dId);
    }

    /** Gives a position back (Interrupted keeps the owner for the record, New clears it). */
    public synchronized boolean releasePosition(String orderNo, int position, String dLoc, String status) throws SQLException {
        Map<String, String> p = getPosition(orderNo, position);
        if (p == null) return false;
        String owner = p.get("started_by");
        if (owner != null && dLoc != null && !owner.isBlank() && !owner.equalsIgnoreCase(dLoc)) return false;
        String sql = "New".equalsIgnoreCase(status)
                ? "UPDATE order_positions SET status = 'New', started_by = NULL, started_at = NULL WHERE order_no = ? AND position = ?"
                : "UPDATE order_positions SET status = '" + status.replace("'", "") + "' WHERE order_no = ? AND position = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, orderNo);
            ps.setInt(2, position);
            ps.executeUpdate();
        }
        recomputeOrderStatus(orderNo);
        return true;
    }

    /** DMS sent a position to one station (or to every matching station when dLoc is empty). */
    public synchronized void assignPosition(String orderNo, int position, String dLoc) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE order_positions SET assigned_to = ? WHERE order_no = ? AND position = ?")) {
            ps.setString(1, dLoc == null || dLoc.isBlank() || "ALL".equalsIgnoreCase(dLoc) ? null : dLoc);
            ps.setString(2, orderNo);
            ps.setInt(3, position);
            ps.executeUpdate();
        }
    }

    /** Order status follows its positions: any Active → Active, all done → Closed, … */
    public synchronized void recomputeOrderStatus(String orderNo) throws SQLException {
        List<Map<String, String>> pos = getOrderPositions(orderNo);
        if (pos.isEmpty()) return;
        int active = 0, done = 0, interrupted = 0, cancelled = 0, fresh = 0;
        for (Map<String, String> p : pos) {
            String s = p.getOrDefault("status", "New");
            if ("Active".equalsIgnoreCase(s)) active++;
            else if (isDone(s)) done++;
            else if ("Interrupted".equalsIgnoreCase(s)) interrupted++;
            else if ("Cancelled".equalsIgnoreCase(s)) cancelled++;
            else fresh++;
        }
        String status;
        if (active > 0) status = "Active";
        else if (interrupted > 0) status = "Interrupted";
        else if (fresh == 0 && done > 0) status = "Closed";
        else if (fresh == 0 && cancelled == pos.size()) status = "Cancelled";
        else if (done > 0) status = "Active";
        else status = "New";
        updateOrderStatus(orderNo, status);
    }

    private static boolean isDone(String s) {
        return "Closed".equalsIgnoreCase(s) || "Finished".equalsIgnoreCase(s);
    }

    /**
     * Result received: the position is closed with station, start and finish recorded even when the
     * station did not claim it first (start/finish from the measurement payload when present).
     */
    public synchronized void completePosition(String orderNo, int position, String dLoc, String started, String finished) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE order_positions SET status = 'Closed',
                    started_by = COALESCE(NULLIF(started_by, ''), ?),
                    started_at = COALESCE(started_at, ?, datetime('now','localtime')),
                    finished_at = CASE WHEN ? IS NOT NULL AND (started_at IS NULL OR ? >= started_at) THEN ?
                                       ELSE datetime('now','localtime') END
                WHERE order_no = ? AND position = ?""")) {
            String fin = blankToNull(finished);
            ps.setString(1, dLoc);
            ps.setString(2, blankToNull(started));
            ps.setString(3, fin);
            ps.setString(4, fin);
            ps.setString(5, fin);
            ps.setString(6, orderNo);
            ps.setInt(7, position);
            ps.executeUpdate();
        }
        recomputeOrderStatus(orderNo);
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }

    /** Attribute value from the MEASUREMENTS element of a stored payload. */
    static String payloadAttr(String xml, String attr) {
        if (xml == null) return null;
        int i = xml.indexOf(" " + attr + "=\"");
        if (i < 0) return null;
        int a = i + attr.length() + 3, b = xml.indexOf('"', a);
        return b < 0 ? null : xml.substring(a, b);
    }

    private static int count(String s, String part) {
        if (s == null) return 0;
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + part.length())) n++;
        return n;
    }

    /**
     * Fills station / start / finish of done positions from their results, adds the missing
     * CLAIMED/RESULT events and the result summary columns (technician, values, out of spec).
     */
    /** Completes stored measurement rows that miss BEFORE / MIN / MAX / UNIT (results stored before the measurement rules). */
    private void repairMeasurements() throws SQLException {
        int n = 0;
        for (Map<String, String> r : query("""
                SELECT id, xml_data FROM test_results
                WHERE xml_data LIKE '%BEFORE=""%' OR xml_data LIKE '%MIN=""%' OR xml_data LIKE '%MAX=""%' OR xml_data LIKE '%UNIT=""%'""")) {
            String x = r.get("xml_data"), fixed = com.workshopnet.protocol.Measurements.normalize(x);
            if (fixed.equals(x)) continue;
            try (PreparedStatement ps = conn.prepareStatement("UPDATE test_results SET xml_data = ? WHERE id = ?")) {
                ps.setString(1, fixed);
                ps.setString(2, r.get("id"));
                ps.executeUpdate();
            }
            n++;
        }
        if (n > 0) LOG.info("Measurement rows completed in " + n + " stored result(s)");
    }

    private void repairPositions() throws SQLException {
        for (Map<String, String> r : query("SELECT id, xml_data FROM test_results WHERE n_values IS NULL")) {
            String x = r.get("xml_data");
            try (PreparedStatement ps = conn.prepareStatement("UPDATE test_results SET technician = ?, n_values = ?, n_bad = ? WHERE id = ?")) {
                ps.setString(1, payloadAttr(x, "TECHNICIAN"));
                ps.setInt(2, count(x, "<M "));
                ps.setInt(3, count(x, "OK=\"false\""));
                ps.setString(4, r.get("id"));
                ps.executeUpdate();
            }
        }
        List<Map<String, String>> broken = query("""
                SELECT p.order_no, p.position, p.did, p.started_by, p.started_at, p.finished_at,
                       t.dloc_sender, t.received_at, t.xml_data, t.result
                FROM order_positions p JOIN test_results t ON t.id = (SELECT MAX(id) FROM test_results x WHERE x.order_no = p.order_no AND x.position = p.position)
                WHERE p.status IN ('Closed', 'Finished') AND (p.started_by IS NULL OR p.started_by = '' OR p.started_at IS NULL OR p.finished_at IS NULL)""");
        for (Map<String, String> b : broken) {
            String x = b.get("xml_data");
            String started = b.get("started_at") != null ? b.get("started_at") : payloadAttr(x, "STARTED");
            String finished = b.get("finished_at") != null ? b.get("finished_at") : payloadAttr(x, "FINISHED");
            if (finished == null || finished.isBlank()) finished = b.get("received_at");
            if (started == null || started.isBlank()) started = finished;
            String by = b.get("started_by") != null && !b.get("started_by").isBlank() ? b.get("started_by") : b.get("dloc_sender");
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE order_positions SET started_by = ?, started_at = ?, finished_at = ? WHERE order_no = ? AND position = ?")) {
                ps.setString(1, by);
                ps.setString(2, started);
                ps.setString(3, finished);
                ps.setString(4, b.get("order_no"));
                ps.setInt(5, Integer.parseInt(b.get("position")));
                ps.executeUpdate();
            }
            boolean hasEvents = !query("SELECT seq FROM events WHERE order_no = ? AND position = ? AND type = 'RESULT' LIMIT 1",
                    b.get("order_no"), b.get("position")).isEmpty();
            if (!hasEvents) {
                insertEventAt(started, "CLAIMED", b.get("order_no"), Integer.parseInt(b.get("position")), b.get("did"), by, "New → Active");
                insertEventAt(finished, "RESULT", b.get("order_no"), Integer.parseInt(b.get("position")), b.get("did"), by, Objects.toString(b.get("result"), ""));
            }
        }
        if (!broken.isEmpty()) LOG.info("Repaired " + broken.size() + " closed position(s) without station / times");
    }

    private void insertEventAt(String ts, String type, String orderNo, int position, String dId, String dLoc, String details) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO events (ts, type, order_no, position, did, dloc, details) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, ts);
            ps.setString(2, type);
            ps.setString(3, orderNo);
            ps.setInt(4, position);
            ps.setString(5, dId);
            ps.setString(6, dLoc);
            ps.setString(7, details);
            ps.executeUpdate();
        }
    }

    public synchronized Map<String, String> getTestResult(long id) throws SQLException {
        List<Map<String, String>> l = query("SELECT * FROM test_results WHERE id = ?", String.valueOf(id));
        return l.isEmpty() ? null : l.getFirst();
    }

    public synchronized void storeTestResult(String orderNo, int position, String dId,
                                String dlocSender, String result, String xmlData) throws SQLException {
        int incomplete = com.workshopnet.protocol.Measurements.incompleteRows(xmlData);
        if (incomplete > 0) {
            LOG.warning("StoreResult from " + dlocSender + " (order " + orderNo + "/" + position + "): " + incomplete
                    + " measurement row(s) incomplete — completed by the measurement rules");
            xmlData = com.workshopnet.protocol.Measurements.normalize(xmlData);
        }
        String sql = """
            INSERT INTO test_results (order_no, position, did, dloc_sender, result, result_flag, xml_data, received_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, datetime('now','localtime'))
        """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, orderNo);
            ps.setInt(2, position);
            ps.setString(3, dId);
            ps.setString(4, dlocSender);
            ps.setString(5, result);
            ps.setString(6, result != null && result.equalsIgnoreCase("OK") ? "OK" : "NOT_OK");
            ps.setString(7, xmlData);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE test_results SET technician = ?, n_values = ?, n_bad = ? WHERE id = (SELECT MAX(id) FROM test_results)")) {
            ps.setString(1, payloadAttr(xmlData, "TECHNICIAN"));
            ps.setInt(2, count(xmlData, "<M "));
            ps.setInt(3, count(xmlData, "OK=\"false\""));
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE order_positions SET result = ? WHERE order_no = ? AND position = ?")) {
            ps.setString(1, result);
            ps.setString(2, orderNo);
            ps.setInt(3, position);
            ps.executeUpdate();
        }
    }

    // === Events ===

    public long addEvent(String type, String orderNo, int position, String dId, String dLoc, String details) {
        long seq = 0;
        synchronized (this) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO events (ts, type, order_no, position, did, dloc, details) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, LocalDateTime.now().format(TS));
                ps.setString(2, type);
                ps.setString(3, orderNo);
                ps.setInt(4, position);
                ps.setString(5, dId);
                ps.setString(6, dLoc);
                ps.setString(7, details);
                ps.executeUpdate();
                try (ResultSet k = ps.getGeneratedKeys()) {
                    if (k.next()) seq = k.getLong(1);
                }
            } catch (SQLException e) {
                LOG.warning("Event not stored: " + e.getMessage());
                return 0;
            }
        }
        synchronized (eventLock) {
            lastEventSeq = Math.max(lastEventSeq, seq);
            eventLock.notifyAll();
        }
        return seq;
    }

    public long getLastEventSeq() { return lastEventSeq; }

    public synchronized List<Map<String, String>> listEvents(long since, int limit) throws SQLException {
        List<Map<String, String>> out = new ArrayList<>();
        String sql = since < 0
                ? "SELECT * FROM (SELECT * FROM events ORDER BY seq DESC LIMIT ?) ORDER BY seq"
                : "SELECT * FROM events WHERE seq > ? ORDER BY seq LIMIT ?";
        synchronized (this) {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                if (since < 0) {
                    ps.setInt(1, limit);
                } else {
                    ps.setLong(1, since);
                    ps.setInt(2, limit);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(rowToMap(rs));
                }
            }
        }
        return out;
    }

    /** Blocks up to waitMs until an event newer than {@code since} exists (long polling). */
    public void awaitEvents(long since, long waitMs) {
        long end = System.currentTimeMillis() + waitMs;
        synchronized (eventLock) {
            while (lastEventSeq <= since) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return;
                try {
                    eventLock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private synchronized void insertVehicle(String vin, String plate, String brandId, String owner,
                               String model, String typeKey, String emissionCode, String kba) throws SQLException {
        String sql = """
            INSERT OR IGNORE INTO vehicles (vin, license_plate, brand_id, country_code, dealer,
            owner_name, model, type_key, emission_code, kba_code)
            VALUES (?, ?, ?, 'DEU', '47111', ?, ?, ?, ?, ?)
        """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, vin);
            ps.setString(2, plate);
            ps.setString(3, brandId);
            ps.setString(4, owner);
            ps.setString(5, model);
            ps.setString(6, typeKey);
            ps.setString(7, emissionCode);
            ps.setString(8, kba);
            ps.executeUpdate();
        }
    }

    public int getOrderCount() {
        return (int) queryLong("SELECT COUNT(*) FROM orders");
    }

    private long queryLong(String sql) {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        } catch (SQLException e) {
            return 0;
        }
    }

    private Map<String, String> rowToMap(ResultSet rs) throws SQLException {
        Map<String, String> map = new LinkedHashMap<>();
        var meta = rs.getMetaData();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            String val = rs.getString(i);
            if (val != null) map.put(meta.getColumnName(i), val);
        }
        return map;
    }
}
