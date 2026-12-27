package com.workshopnet.server;

import org.w3c.dom.*;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Logger;

/**
 * Handles incoming Workshop-Net XML requests and produces XML responses.
 * Implements the XMLMSG DTD 1.4.0.0 / WorkshopOrder 1.4.1.0 protocol.
 *
 * Supported operations:
 * - ListOrder, GetOrder, GetVehicle, SearchOrder, CreateOrder
 * - UpdateOrderStatus / ClaimOrder: STATUS=Active with DLOC takes a position into work.
 *   The first station wins; later stations get ERROR CODE="ALREADY_TAKEN" STARTED_BY="…".
 * - StartOrder: DMS sends a position to one station (TARGET_DLOC) or to all (ALL)
 * - StoreResult: receive test results from equipment
 * - ServiceLogin/ServiceLogout: register/unregister services (repeated login = heartbeat)
 * - GetEvents: event stream after SINCE, optional WAIT (ms) for long polling
 * - ListResults, ListEquipment: data for the DMS reports and device map
 */
public class RequestHandler {

    private static final Logger LOG = Logger.getLogger(RequestHandler.class.getName());
    private static final String XMLMSG_VERSION = "1.4.0.0";
    private static final String WO_VERSION = "1.4.1.0";
    private static final long MAX_WAIT_MS = 25_000;

    private final DataStore dataStore;
    private final ServiceRegistry registry;

    public RequestHandler(DataStore dataStore, ServiceRegistry registry) {
        this.dataStore = dataStore;
        this.registry = registry;
    }

    public String processRequest(String xmlRequest) {
        try {
            Document doc = parseXml(xmlRequest);
            Element root = doc.getDocumentElement();

            NodeList requests = root.getElementsByTagName("REQUEST");
            if (requests.getLength() == 0) {
                return buildError("NO_REQUEST", "No REQUEST element found");
            }

            Element requestEl = (Element) requests.item(0);
            String requestName = requestEl.getAttribute("NAME");
            String requestId = requestEl.getAttribute("ID");
            Map<String, String> params = extractParams(requestEl);

            if (!"GetEvents".equals(requestName) && !"ServiceLogin".equals(requestName)
                    && !"ListOrder".equals(requestName) && !"ListEquipment".equals(requestName)) {
                LOG.info("Processing request: " + requestName + " (ID=" + requestId + ")");
            }

            return switch (requestName) {
                case "ListOrder" -> handleListOrder(requestId, params);
                case "GetOrder" -> handleGetOrder(requestId, params);
                case "GetVehicle" -> handleGetVehicle(requestId, params);
                case "SearchOrder" -> handleSearchOrder(requestId, params);
                case "CreateOrder" -> handleCreateOrder(requestId, requestEl, params);
                case "UpdateOrderStatus" -> handleUpdateOrderStatus(requestId, params);
                case "ClaimOrder" -> handleClaim(requestId, "ClaimOrder", params);
                case "StartOrder" -> handleStartOrder(requestId, params);
                case "StoreResult" -> handleStoreResult(requestId, requestEl, params);
                case "ServiceLogin" -> handleServiceLogin(requestId, params);
                case "ServiceLogout" -> handleServiceLogout(requestId, params);
                case "GetEvents" -> handleGetEvents(requestId, params);
                case "ListResults" -> handleListResults(requestId, params);
                case "GetResult" -> handleGetResult(requestId, params);
                case "ListEquipment" -> handleListEquipment(requestId);
                case "GetDossier" -> handleGetDossier(requestId, params);
                case "AddComment" -> handleAddComment(requestId, params);
                default -> buildError("UNKNOWN_REQUEST", "Unknown request: " + requestName);
            };

        } catch (Exception e) {
            LOG.severe("Error processing request: " + e.getMessage());
            return buildError("PARSE_ERROR", e.getMessage());
        }
    }

    // === Request Handlers ===

    private String handleListOrder(String requestId, Map<String, String> params) throws Exception {
        synchronized (dataStore) { return handleListOrderLocked(requestId, params); }
    }

    private String handleListOrderLocked(String requestId, Map<String, String> params) throws Exception {
        String country = params.getOrDefault("COUNTRY_CODE", "DEU");
        String dealer = params.getOrDefault("DEALER", "47111");

        List<Map<String, String>> orders = dataStore.listOrders(country, dealer, "1".equals(params.get("OPEN_ONLY")));

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "ListOrder", requestId);
        Element data = addElement(doc, response, "DATA", null);
        data.setAttribute("LAST_EVENT", String.valueOf(dataStore.getLastEventSeq()));

        for (Map<String, String> order : orders) {
            data.appendChild(buildOrderElement(doc, order));
        }
        return docToString(doc);
    }

    private String handleGetOrder(String requestId, Map<String, String> params) throws Exception {
        synchronized (dataStore) { return handleGetOrderLocked(requestId, params); }
    }

    private String handleGetOrderLocked(String requestId, Map<String, String> params) throws Exception {
        String orderNo = params.get("ORDER_NO");
        if (orderNo == null) return buildError("MISSING_PARAM", "ORDER_NO is required");

        Map<String, String> order = dataStore.getOrder(orderNo);
        if (order == null) return buildError("NOT_FOUND", "Order not found: " + orderNo);

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "GetOrder", requestId);
        Element data = addElement(doc, response, "DATA", null);
        data.appendChild(buildOrderElement(doc, order));
        return docToString(doc);
    }

    private String handleGetVehicle(String requestId, Map<String, String> params) throws Exception {
        String vin = params.get("VIN");
        if (vin == null) return buildError("MISSING_PARAM", "VIN is required");

        Map<String, String> vehicle = dataStore.getVehicle(vin);
        if (vehicle == null) return buildError("NOT_FOUND", "Vehicle not found: " + vin);

        List<Map<String, String>> orders = dataStore.searchOrders(vin);

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "GetVehicle", requestId);
        Element data = addElement(doc, response, "DATA", null);
        for (Map<String, String> order : orders) {
            data.appendChild(buildOrderElement(doc, order));
        }
        return docToString(doc);
    }

    private String handleSearchOrder(String requestId, Map<String, String> params) throws Exception {
        String plate = params.get("LICENSE_PLATE");
        String query = params.get("QUERY");

        List<Map<String, String>> results;
        if (plate != null) {
            results = dataStore.searchByPlate(plate);
        } else if (query != null) {
            results = dataStore.searchOrders(query);
        } else {
            return buildError("MISSING_PARAM", "LICENSE_PLATE or QUERY required");
        }

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "SearchOrder", requestId);
        Element data = addElement(doc, response, "DATA", null);
        for (Map<String, String> order : results) {
            data.appendChild(buildOrderElement(doc, order));
        }
        return docToString(doc);
    }

    private String handleCreateOrder(String requestId, Element requestEl, Map<String, String> params) throws Exception {
        NodeList orderNodes = requestEl.getElementsByTagName("ORDER");
        if (orderNodes.getLength() == 0) return buildError("MISSING_DATA", "ORDER element required");

        Element orderEl = (Element) orderNodes.item(0);
        String orderNo = getElementText(orderEl, "ORDER_NO");
        if (orderNo == null) {
            orderNo = java.time.LocalDateTime.now().format(
                    java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        }

        String brandId = orderEl.getAttribute("BRAND_ID");
        if (brandId.isEmpty()) brandId = params.getOrDefault("BRAND_ID", "V");
        String dealer = orderEl.getAttribute("DEALER");
        if (dealer.isEmpty()) dealer = params.getOrDefault("DEALER", "47111");

        Element typeEl = getFirstElement(orderEl, "ORDER_TYPE");
        String typeCode = typeEl != null ? typeEl.getTextContent().trim() : "N";

        String status = getElementText(orderEl, "ORDER_STATUS");
        if (status == null) status = "New";
        String date = getElementText(orderEl, "DATE");
        if (date == null) date = java.time.LocalDate.now().toString();
        String advisor = getElementText(orderEl, "SERVICE_ADVISOR");

        Element custRefEl = getFirstElement(orderEl, "CUSTOMER_REF");
        String custRef = custRefEl != null ? custRefEl.getTextContent().trim() : null;

        Element vehRefEl = getFirstElement(orderEl, "VEHICLE_REF");
        String vin = vehRefEl != null ? vehRefEl.getTextContent().trim() : null;

        String plate = null, owner = null, model = null;
        Element vehicleData = getFirstElement(orderEl, "VEHICLE_DATA");
        if (vehicleData != null) {
            plate = getElementText(vehicleData, "LICENSE_PLATE");
            owner = getElementText(vehicleData, "OWNER_NAME");
            model = getElementText(vehicleData, "MODEL");
        }
        if (vin != null) {
            Map<String, String> vehicle = dataStore.getVehicle(vin);
            if (vehicle != null) {
                if (plate == null) plate = vehicle.get("license_plate");
                if (owner == null) owner = vehicle.get("owner_name");
                if (model == null) model = vehicle.get("model");
            }
        }
        double gross = 0;
        Element valueEl = getFirstElement(orderEl, "AMOUNT");
        if (valueEl != null) gross = parseDouble(valueEl.getTextContent());

        dataStore.insertOrder(orderNo, brandId, dealer, typeCode, status, date, advisor,
                custRef, vin, plate, owner, model, gross, 0, 0, 0, 0);
        dataStore.ensureMasterData(vin, plate, owner, model, custRef);

        NodeList posNodes = orderEl.getElementsByTagName("ORDER_POSITION");
        for (int i = 0; i < posNodes.getLength(); i++) {
            Element posEl = (Element) posNodes.item(i);
            String posStr = posEl.getAttribute("POSITION");
            int pos = posStr != null && !posStr.isEmpty() ? Integer.parseInt(posStr) : (i + 1) * 10;
            String dId = posEl.getAttribute("DID");
            String desc = getElementText(posEl, "DESCRIPTION");
            dataStore.insertPosition(orderNo, pos, dId, desc);
        }
        String target = params.get("TARGET_DLOC");
        if (target != null && !target.isBlank() && !"ALL".equalsIgnoreCase(target)) {
            for (Map<String, String> p : dataStore.getOrderPositions(orderNo)) {
                dataStore.assignPosition(orderNo, Integer.parseInt(p.get("position")), target);
            }
        }
        dataStore.addEvent("CREATED", orderNo, 0, null, params.getOrDefault("DLOC", "DMS"),
                posNodes.getLength() + " position(s)" + (plate != null ? " · " + plate : ""));

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "CreateOrder", requestId);
        Element data = addElement(doc, response, "DATA", null);
        addElement(doc, data, "ORDER_NO", orderNo);
        addElement(doc, data, "STATUS", "Created");

        LOG.info("Order created: " + orderNo);
        return docToString(doc);
    }

    private String handleUpdateOrderStatus(String requestId, Map<String, String> params) throws Exception {
        String orderNo = params.get("ORDER_NO");
        String posStr = params.get("POSITION");
        String status = params.get("STATUS");
        String dLoc = params.get("DLOC");

        if (orderNo == null || status == null) {
            return buildError("MISSING_PARAM", "ORDER_NO and STATUS required");
        }

        if (posStr != null) {
            int pos = Integer.parseInt(posStr);
            if ("Active".equalsIgnoreCase(status)) {
                return handleClaim(requestId, "UpdateOrderStatus", params);
            }
            if (dLoc != null && !dLoc.isBlank() && ("New".equalsIgnoreCase(status) || "Interrupted".equalsIgnoreCase(status))) {
                if (!dataStore.releasePosition(orderNo, pos, dLoc, status)) {
                    return buildError("NOT_OWNER", "Position is owned by another station");
                }
                Map<String, String> p = dataStore.getPosition(orderNo, pos);
                dataStore.addEvent("RELEASED", orderNo, pos, p != null ? p.get("did") : null, dLoc, "→ " + status);
            } else {
                dataStore.updatePositionStatus(orderNo, pos, status);
                Map<String, String> p = dataStore.getPosition(orderNo, pos);
                dataStore.addEvent("STATUS", orderNo, pos, p != null ? p.get("did") : null,
                        dLoc != null ? dLoc : "DMS", "→ " + status);
            }
        } else {
            dataStore.updateOrderStatus(orderNo, status);
            dataStore.addEvent("STATUS", orderNo, 0, null, dLoc != null ? dLoc : "DMS", "Order → " + status);
        }

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "UpdateOrderStatus", requestId);
        addElement(doc, response, "STATUS", "Updated");
        return docToString(doc);
    }

    /** Takes ORDER_NO/POSITION into work for DLOC; first station wins. */
    private String handleClaim(String requestId, String name, Map<String, String> params) throws Exception {
        String orderNo = params.get("ORDER_NO");
        String posStr = params.get("POSITION");
        String dLoc = params.getOrDefault("DLOC", "").trim();
        if (orderNo == null || posStr == null) return buildError("MISSING_PARAM", "ORDER_NO and POSITION required");
        if (dLoc.isEmpty()) dLoc = "UNKNOWN";
        int pos = Integer.parseInt(posStr);

        DataStore.ClaimResult r = dataStore.claimPosition(orderNo, pos, dLoc);
        if (!r.taken()) {
            String who = r.startedBy() != null ? r.startedBy() : "-";
            dataStore.addEvent("REJECTED", orderNo, pos, r.dId(), dLoc,
                    "Already " + ("Active".equalsIgnoreCase(r.status()) ? "taken by " + who : r.status()));
            return """
                <?xml version="1.0" encoding="UTF-8"?>
                <MESSAGE DTD="XMLMSG" VERSION="%s">
                    <RESULT>
                        <ERROR CODE="ALREADY_TAKEN" STARTED_BY="%s" STATUS="%s">Position %d of order %s is already %s</ERROR>
                    </RESULT>
                </MESSAGE>
                """.formatted(XMLMSG_VERSION, who, r.status(), pos, orderNo,
                    "Active".equalsIgnoreCase(r.status()) ? "taken by " + who : r.status());
        }

        dataStore.addEvent("CLAIMED", orderNo, pos, r.dId(), dLoc, "New → Active");
        for (String other : registry.locationsForFamily(r.dId())) {
            if (!other.equalsIgnoreCase(dLoc) && registry.isOnline(other)) {
                dataStore.addEvent("HIDDEN", orderNo, pos, r.dId(), other, "Taken by " + dLoc);
            }
        }

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, name, requestId);
        addElement(doc, response, "STATUS", "Claimed");
        addElement(doc, response, "STARTED_BY", dLoc);
        return docToString(doc);
    }

    private String handleStartOrder(String requestId, Map<String, String> params) throws Exception {
        String orderNo = params.get("ORDER_NO");
        String posStr = params.get("POSITION");
        String targetDLoc = params.getOrDefault("TARGET_DLOC", "ALL");

        if (orderNo == null || posStr == null) {
            return buildError("MISSING_PARAM", "ORDER_NO and POSITION required");
        }

        int position = Integer.parseInt(posStr);
        Map<String, String> p = dataStore.getPosition(orderNo, position);
        if (p == null) return buildError("NOT_FOUND", "Position not found");
        String st = p.getOrDefault("status", "New");
        if ("Active".equalsIgnoreCase(st)) {
            return buildError("ALREADY_TAKEN", "Position is already in work at " + p.getOrDefault("started_by", "-"));
        }
        if (!"New".equalsIgnoreCase(st) && !"Interrupted".equalsIgnoreCase(st)) {
            dataStore.updatePositionStatus(orderNo, position, "New");
        }
        dataStore.assignPosition(orderNo, position, targetDLoc);
        dataStore.addEvent("ASSIGNED", orderNo, position, p.get("did"),
                "ALL".equalsIgnoreCase(targetDLoc) ? "ALL" : targetDLoc, "Sent by DMS");

        LOG.info("Start command: order=" + orderNo + " pos=" + position + " target=" + targetDLoc);

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "StartOrder", requestId);
        addElement(doc, response, "STATUS", "Started");
        addElement(doc, response, "ORDER_NO", orderNo);
        addElement(doc, response, "POSITION", posStr);
        return docToString(doc);
    }

    private String handleStoreResult(String requestId, Element requestEl, Map<String, String> params) throws Exception {
        String orderNo = params.get("ORDER_NO");
        String posStr = params.get("POSITION");
        String dId = params.get("DID");
        String dLoc = params.get("DLOC");
        String result = params.get("RESULT");
        String details = params.getOrDefault("DETAILS", "");
        Element measurements = getFirstElement(requestEl, "MEASUREMENTS");
        if (measurements != null) details = elementToString(measurements);

        if (orderNo != null && posStr != null) {
            int position = Integer.parseInt(posStr);
            dataStore.storeTestResult(orderNo, position, dId, dLoc, result, details);
            dataStore.completePosition(orderNo, position, dLoc, DataStore.payloadAttr(details, "STARTED"), DataStore.payloadAttr(details, "FINISHED"));
            dataStore.addEvent("RESULT", orderNo, position, dId, dLoc, result != null ? result : "");
        }

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "StoreResult", requestId);
        addElement(doc, response, "STATUS", "Stored");
        return docToString(doc);
    }

    private String handleServiceLogin(String requestId, Map<String, String> params) {
        String dId = params.getOrDefault("DID", "");
        String dLoc = params.getOrDefault("DLOC", "");
        int priority = Integer.parseInt(params.getOrDefault("PRIORITY", "5"));
        int diQual = Integer.parseInt(params.getOrDefault("DIQUAL", "1"));
        int doQual = Integer.parseInt(params.getOrDefault("DOQUAL", "1"));
        String info = params.getOrDefault("INFO", "");

        if (registry.registerService(dId, dLoc, priority, diQual, doQual, info)) {
            dataStore.addEvent("ONLINE", null, 0, dId, dLoc, info);
        }
        return buildSimpleResponse("ServiceLogin", requestId, "OK");
    }

    private String handleServiceLogout(String requestId, Map<String, String> params) {
        String dId = params.getOrDefault("DID", "");
        String dLoc = params.getOrDefault("DLOC", "");
        registry.unregisterService(dId, dLoc);
        dataStore.addEvent("OFFLINE", null, 0, dId, dLoc, "Logged out");
        return buildSimpleResponse("ServiceLogout", requestId, "OK");
    }

    private String handleGetEvents(String requestId, Map<String, String> params) throws Exception {
        long since = Long.parseLong(params.getOrDefault("SINCE", "-1"));
        long wait = Math.min(MAX_WAIT_MS, Long.parseLong(params.getOrDefault("WAIT", "0")));
        int limit = Integer.parseInt(params.getOrDefault("LIMIT", "500"));
        if (since >= 0 && wait > 0) dataStore.awaitEvents(since, wait);

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "GetEvents", requestId);
        Element data = addElement(doc, response, "DATA", null);
        data.setAttribute("LAST", String.valueOf(dataStore.getLastEventSeq()));
        String forOrder = params.get("ORDER_NO");
        List<Map<String, String>> evs = forOrder != null && !forOrder.isBlank()
                ? dataStore.query("SELECT * FROM events WHERE order_no = ? ORDER BY seq", forOrder)
                : dataStore.listEvents(since, limit);
        for (Map<String, String> e : evs) {
            data.appendChild(eventElement(doc, e));
        }
        return docToString(doc);
    }

    private Element eventElement(Document doc, Map<String, String> e) {
        {
            Element ev = doc.createElement("EVENT");
            ev.setAttribute("SEQ", e.getOrDefault("seq", "0"));
            ev.setAttribute("TIME", e.getOrDefault("ts", ""));
            ev.setAttribute("TYPE", e.getOrDefault("type", ""));
            setAttrIfPresent(ev, "ORDER_NO", e.get("order_no"));
            setAttrIfPresent(ev, "POSITION", e.get("position"));
            setAttrIfPresent(ev, "DID", e.get("did"));
            setAttrIfPresent(ev, "DLOC", e.get("dloc"));
            ev.setTextContent(e.getOrDefault("details", ""));
            return ev;
        }
    }

    /**
     * Everything the DMS shows about one order: the order, its vehicle (full specification and
     * equipment), the customer (contacts, terms, notes), ownership history, comments, every order of
     * the vehicle, all their results and events.
     */
    private String handleGetDossier(String requestId, Map<String, String> params) throws Exception {
        synchronized (dataStore) { return handleGetDossierLocked(requestId, params); }
    }

    private String handleGetDossierLocked(String requestId, Map<String, String> params) throws Exception {
        String orderNo = params.get("ORDER_NO");
        String vin = params.get("VIN");
        Map<String, String> order = orderNo != null ? dataStore.getOrder(orderNo) : null;
        if (order == null && vin != null) {
            List<Map<String, String>> l = dataStore.query("SELECT * FROM orders WHERE vehicle_ref = ? ORDER BY date DESC, order_no DESC LIMIT 1", vin);
            if (!l.isEmpty()) order = l.getFirst();
        }
        if (order == null && vin == null) return buildError("NOT_FOUND", "Order not found: " + orderNo);
        if (order != null) vin = order.get("vehicle_ref");

        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "GetDossier", requestId);
        Element data = addElement(doc, response, "DATA", null);
        if (order != null) data.appendChild(buildOrderElement(doc, order));

        Map<String, String> vehicle = vin != null ? dataStore.getVehicle(vin) : null;
        if (vehicle != null) {
            Element v = doc.createElement("VEHICLE");
            for (Map.Entry<String, String> e : vehicle.entrySet()) {
                if (e.getKey().equals("equipment")) continue;
                v.setAttribute(e.getKey().toUpperCase(), e.getValue());
            }
            String eq = vehicle.get("equipment");
            if (eq != null) for (String item : eq.split(";")) if (!item.isBlank()) addElement(doc, v, "ITEM", item.trim());
            data.appendChild(v);
        }

        String custRef = order != null ? order.get("customer_ref") : null;
        if (custRef == null && vin != null) {
            List<Map<String, String>> o = dataStore.query("SELECT customer_ref FROM vehicle_owners WHERE vin = ? AND to_date IS NULL AND customer_ref IS NOT NULL", vin);
            if (!o.isEmpty()) custRef = o.getFirst().get("customer_ref");
        }
        Map<String, String> customer = dataStore.getCustomer(custRef);
        if (customer != null) {
            Element c = doc.createElement("CUSTOMER");
            customer.forEach((k, val) -> c.setAttribute(k.toUpperCase(), val));
            List<Map<String, String>> vehicles = dataStore.query(
                    "SELECT DISTINCT vehicle_ref, license_plate, vehicle_model FROM orders WHERE customer_ref = ?", custRef);
            for (Map<String, String> cv : vehicles) {
                Element ve = doc.createElement("CUSTOMER_VEHICLE");
                cv.forEach((k, val) -> ve.setAttribute(k.toUpperCase(), val));
                c.appendChild(ve);
            }
            data.appendChild(c);
        }

        if (vin != null) {
            for (Map<String, String> o : dataStore.query("SELECT * FROM vehicle_owners WHERE vin = ? ORDER BY from_date", vin)) {
                Element el = doc.createElement("OWNER");
                o.forEach((k, val) -> el.setAttribute(k.toUpperCase(), val));
                data.appendChild(el);
            }
        }
        for (Map<String, String> cm : dataStore.query(
                "SELECT * FROM customer_comments WHERE (vin = ? OR customer_ref = ?) ORDER BY ts DESC",
                vin == null ? "" : vin, custRef == null ? "" : custRef)) {
            Element el = doc.createElement("COMMENT");
            cm.forEach((k, val) -> { if (!k.equals("text")) el.setAttribute(k.toUpperCase(), val); });
            el.setTextContent(cm.getOrDefault("text", ""));
            data.appendChild(el);
        }

        Element history = addElement(doc, data, "HISTORY", null);
        List<Map<String, String>> orders = vin == null ? List.of()
                : dataStore.query("SELECT * FROM orders WHERE vehicle_ref = ? ORDER BY date DESC, order_no DESC", vin);
        for (Map<String, String> o : orders) history.appendChild(buildOrderElement(doc, o));

        for (Map<String, String> o : orders) {
            for (Map<String, String> r : dataStore.query("SELECT * FROM test_results WHERE order_no = ? ORDER BY id", o.get("order_no"))) {
                data.appendChild(resultElement(doc, r));
            }
            for (Map<String, String> e : dataStore.query("SELECT * FROM events WHERE order_no = ? ORDER BY seq", o.get("order_no"))) {
                data.appendChild(eventElement(doc, e));
            }
        }
        return docToString(doc);
    }

    private String handleAddComment(String requestId, Map<String, String> params) throws Exception {
        String text = params.get("TEXT");
        if (text == null || text.isBlank()) return buildError("MISSING_PARAM", "TEXT required");
        dataStore.addComment(params.get("CUSTOMER_REF"), params.get("VIN"), params.get("ORDER_NO"),
                params.getOrDefault("AUTHOR", params.getOrDefault("DLOC", "DMS")), text);
        return buildSimpleResponse("AddComment", requestId, "OK");
    }

    private Element resultElement(Document doc, Map<String, String> r) {
        return resultElement(doc, r, true);
    }

    private Element resultElement(Document doc, Map<String, String> r, boolean full) {
        Element el = doc.createElement("TEST_RESULT");
        el.setAttribute("ID", r.getOrDefault("id", "0"));
        el.setAttribute("TIME", r.getOrDefault("received_at", ""));
        setAttrIfPresent(el, "ORDER_NO", r.get("order_no"));
        setAttrIfPresent(el, "POSITION", r.get("position"));
        setAttrIfPresent(el, "DID", r.get("did"));
        setAttrIfPresent(el, "DLOC", r.get("dloc_sender"));
        setAttrIfPresent(el, "RESULT", r.get("result"));
        setAttrIfPresent(el, "TECHNICIAN", r.get("technician"));
        setAttrIfPresent(el, "NVALUES", r.get("n_values"));
        setAttrIfPresent(el, "NBAD", r.get("n_bad"));
        if (full) el.setTextContent(r.getOrDefault("xml_data", ""));
        return el;
    }

    private String handleListResults(String requestId, Map<String, String> params) throws Exception {
        int limit = Integer.parseInt(params.getOrDefault("LIMIT", "100000"));
        boolean full = "1".equals(params.get("DETAILS"));
        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "ListResults", requestId);
        Element data = addElement(doc, response, "DATA", null);
        for (Map<String, String> r : full ? dataStore.listTestResults(limit) : dataStore.listTestResultsLight(limit)) {
            data.appendChild(resultElement(doc, r, full));
        }
        return docToString(doc);
    }

    private String handleGetResult(String requestId, Map<String, String> params) throws Exception {
        long id = Long.parseLong(params.getOrDefault("ID", "0"));
        Map<String, String> r = dataStore.getTestResult(id);
        if (r == null) return buildError("NOT_FOUND", "Result " + id + " not found");
        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "GetResult", requestId);
        Element data = addElement(doc, response, "DATA", null);
        data.appendChild(resultElement(doc, r, true));
        return docToString(doc);
    }

    private String handleListEquipment(String requestId) throws Exception {
        Document doc = createResponseDoc();
        Element response = createResponseElement(doc, "ListEquipment", requestId);
        Element data = addElement(doc, response, "DATA", null);
        Map<String, Map<String, String>> busy = new HashMap<>();
        for (Map<String, String> p : dataStore.activePositions()) {
            String by = p.get("started_by");
            if (by != null) busy.put(by.toUpperCase(), p);
        }
        Set<String> seen = new HashSet<>();
        for (ServiceRegistry.RegisteredService s : registry.getAllServices()) {
            if (!seen.add(s.dLoc().toUpperCase())) continue;
            data.appendChild(stationElement(doc, s.dLoc(), s.dId(), s.info(), busy.remove(s.dLoc().toUpperCase())));
        }
        for (Map.Entry<String, Map<String, String>> e : busy.entrySet()) {
            data.appendChild(stationElement(doc, e.getKey(), e.getValue().get("did"), "", e.getValue()));
        }
        return docToString(doc);
    }

    private Element stationElement(Document doc, String dLoc, String dId, String info, Map<String, String> busyPos) {
        Element el = doc.createElement("STATION");
        el.setAttribute("DLOC", dLoc);
        setAttrIfPresent(el, "DID", dId);
        setAttrIfPresent(el, "INFO", info);
        el.setAttribute("LAST_SEEN", String.valueOf(registry.lastSeen(dLoc)));
        el.setAttribute("ONLINE", String.valueOf(registry.isOnline(dLoc)));
        if (busyPos != null) {
            el.setAttribute("BUSY_ORDER", busyPos.getOrDefault("order_no", ""));
            el.setAttribute("BUSY_POSITION", busyPos.getOrDefault("position", "0"));
            setAttrIfPresent(el, "BUSY_DID", busyPos.get("did"));
            setAttrIfPresent(el, "BUSY_SINCE", busyPos.get("started_at"));
        }
        return el;
    }

    // === XML Building Helpers ===

    private Element buildOrderElement(Document doc, Map<String, String> order) throws Exception {
        Element orderEl = doc.createElement("ORDER");
        setAttrIfPresent(orderEl, "BRAND_ID", order.get("brand_id"));
        setAttrIfPresent(orderEl, "COUNTRY_CODE", order.get("country_code"));
        setAttrIfPresent(orderEl, "DEALER", order.get("dealer"));
        setAttrIfPresent(orderEl, "REGION", order.getOrDefault("region", " "));
        setAttrIfPresent(orderEl, "OID", order.get("oid"));

        addElement(doc, orderEl, "ORDER_NO", order.get("order_no"));

        Element typeEl = doc.createElement("ORDER_TYPE");
        typeEl.setAttribute("ACTION", order.getOrDefault("order_type_action", "Normal"));
        typeEl.setAttribute("TYPE", order.getOrDefault("order_type_type", "Normal"));
        typeEl.setTextContent(order.getOrDefault("order_type_code", "N"));
        orderEl.appendChild(typeEl);

        addElement(doc, orderEl, "ORDER_STATUS", order.getOrDefault("status", "New"));
        addElement(doc, orderEl, "DATE", order.get("date"));
        addElement(doc, orderEl, "SERVICE_ADVISOR", order.get("service_advisor"));

        if (order.get("customer_ref") != null) {
            Element custRef = doc.createElement("CUSTOMER_REF");
            setAttrIfPresent(custRef, "BRAND_ID", order.get("brand_id"));
            setAttrIfPresent(custRef, "COUNTRY_CODE", order.get("country_code"));
            setAttrIfPresent(custRef, "DEALER", order.get("dealer"));
            custRef.setAttribute("REGION", " ");
            custRef.setTextContent(order.get("customer_ref"));
            orderEl.appendChild(custRef);
        }

        if (order.get("vehicle_ref") != null) {
            Element vehRef = doc.createElement("VEHICLE_REF");
            setAttrIfPresent(vehRef, "BRAND_ID", order.get("brand_id"));
            setAttrIfPresent(vehRef, "COUNTRY_CODE", order.get("country_code"));
            setAttrIfPresent(vehRef, "DEALER", order.get("dealer"));
            vehRef.setAttribute("ORIGIN", "DMS");
            vehRef.setAttribute("REGION", " ");
            vehRef.setTextContent(order.get("vehicle_ref"));
            orderEl.appendChild(vehRef);
        }

        String vModel = order.get("vehicle_model");
        String vPlate = order.get("license_plate");
        String vOwner = order.get("owner_name");
        if (vModel != null || vPlate != null || vOwner != null) {
            Element vehicleData = doc.createElement("VEHICLE_DATA");
            if (vPlate != null) addElement(doc, vehicleData, "LICENSE_PLATE", vPlate);
            if (vOwner != null) addElement(doc, vehicleData, "OWNER_NAME", vOwner);
            if (vModel != null) addElement(doc, vehicleData, "MODEL", vModel);
            orderEl.appendChild(vehicleData);
        }

        double gross = parseDouble(order.get("gross_amount"));
        if (gross > 0) {
            Element valueEl = doc.createElement("ORDER_VALUE");
            setAttrIfPresent(valueEl, "BRAND_ID", order.get("brand_id"));
            setAttrIfPresent(valueEl, "COUNTRY_CODE", order.get("country_code"));
            setAttrIfPresent(valueEl, "DEALER", order.get("dealer"));
            setAttrIfPresent(valueEl, "DATE", order.get("date"));
            valueEl.setAttribute("REGION", " ");

            String currency = order.getOrDefault("currency", "EUR");

            Element amount = doc.createElement("AMOUNT");
            amount.setAttribute("CURRENCY", currency);
            amount.setAttribute("TYPE", "GROSS");
            amount.setTextContent(String.format(Locale.US, "%.2f", gross));
            valueEl.appendChild(amount);

            Element tax = doc.createElement("TAX_AMOUNT");
            tax.setAttribute("CURRENCY", currency);
            tax.setAttribute("TAXCODE", order.getOrDefault("tax_code", "19.00"));
            tax.setTextContent(String.format(Locale.US, "%.2f", parseDouble(order.get("tax_amount"))));
            valueEl.appendChild(tax);

            Element wages = doc.createElement("WAGES_AMOUNT");
            wages.setAttribute("CURRENCY", currency);
            wages.setAttribute("TYPE", "NET");
            wages.setTextContent(String.format(Locale.US, "%.2f", parseDouble(order.get("wages_amount"))));
            valueEl.appendChild(wages);

            Element material = doc.createElement("MATERIAL_AMOUNT");
            material.setAttribute("CURRENCY", currency);
            material.setAttribute("TYPE", "NET");
            material.setTextContent(String.format(Locale.US, "%.2f", parseDouble(order.get("material_amount"))));
            valueEl.appendChild(material);

            orderEl.appendChild(valueEl);
        }

        String orderNo = order.get("order_no");
        if (orderNo != null) {
            for (Map<String, String> pos : dataStore.getOrderPositions(orderNo)) {
                Element posEl = doc.createElement("ORDER_POSITION");
                posEl.setAttribute("POSITION", pos.getOrDefault("position", "0"));
                posEl.setAttribute("DID", pos.getOrDefault("did", ""));
                addElement(doc, posEl, "DESCRIPTION", pos.get("description"));
                addElement(doc, posEl, "STATUS", pos.getOrDefault("status", "New"));
                if (pos.get("result") != null) addElement(doc, posEl, "RESULT", pos.get("result"));
                if (pos.get("started_by") != null) addElement(doc, posEl, "STARTED_BY", pos.get("started_by"));
                if (pos.get("started_at") != null) addElement(doc, posEl, "STARTED_AT", pos.get("started_at"));
                if (pos.get("finished_at") != null) addElement(doc, posEl, "FINISHED_AT", pos.get("finished_at"));
                if (pos.get("assigned_to") != null) addElement(doc, posEl, "ASSIGNED_TO", pos.get("assigned_to"));
                orderEl.appendChild(posEl);
            }
        }
        return orderEl;
    }

    // === XML Utility Methods ===

    private Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private Map<String, String> extractParams(Element requestEl) {
        Map<String, String> params = new HashMap<>();
        NodeList paramNodes = requestEl.getElementsByTagName("PARAM");
        for (int i = 0; i < paramNodes.getLength(); i++) {
            Element p = (Element) paramNodes.item(i);
            params.put(p.getAttribute("NAME"), p.getAttribute("VALUE"));
        }
        return params;
    }

    private Document createResponseDoc() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.newDocument();

        Element message = doc.createElement("MESSAGE");
        message.setAttribute("DTD", "XMLMSG");
        message.setAttribute("VERSION", XMLMSG_VERSION);
        doc.appendChild(message);

        Element result = doc.createElement("RESULT");
        message.appendChild(result);
        return doc;
    }

    private Element createResponseElement(Document doc, String name, String requestId) {
        Element result = (Element) doc.getElementsByTagName("RESULT").item(0);
        Element response = doc.createElement("RESPONSE");
        response.setAttribute("DTD", "WorkshopOrder");
        response.setAttribute("ID", requestId);
        response.setAttribute("NAME", name);
        response.setAttribute("VERSION", WO_VERSION);
        result.appendChild(response);
        return response;
    }

    private Element addElement(Document doc, Element parent, String name, String value) {
        Element el = doc.createElement(name);
        if (value != null) el.setTextContent(value);
        parent.appendChild(el);
        return el;
    }

    private void setAttrIfPresent(Element el, String name, String value) {
        if (value != null && !value.isEmpty()) el.setAttribute(name, value);
    }

    private Element getFirstElement(Element parent, String tagName) {
        NodeList list = parent.getElementsByTagName(tagName);
        return list.getLength() > 0 ? (Element) list.item(0) : null;
    }

    private String getElementText(Element parent, String tagName) {
        Element el = getFirstElement(parent, tagName);
        return el != null ? el.getTextContent().trim() : null;
    }

    private String elementToString(Element el) throws Exception {
        Transformer t = TransformerFactory.newInstance().newTransformer();
        t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        StringWriter sw = new StringWriter();
        t.transform(new DOMSource(el), new StreamResult(sw));
        return sw.toString();
    }

    private String docToString(Document doc) throws Exception {
        TransformerFactory tf = TransformerFactory.newInstance();
        Transformer t = tf.newTransformer();
        t.setOutputProperty(OutputKeys.INDENT, "yes");
        t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
        StringWriter sw = new StringWriter();
        t.transform(new DOMSource(doc), new StreamResult(sw));
        return sw.toString();
    }

    private String buildError(String code, String message) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <MESSAGE DTD="XMLMSG" VERSION="%s">
                <RESULT>
                    <ERROR CODE="%s">%s</ERROR>
                </RESULT>
            </MESSAGE>
            """.formatted(XMLMSG_VERSION, code, message);
    }

    private String buildSimpleResponse(String name, String requestId, String status) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <MESSAGE DTD="XMLMSG" VERSION="%s">
                <RESULT>
                    <RESPONSE DTD="WorkshopOrder" ID="%s" NAME="%s" VERSION="%s">
                        <STATUS>%s</STATUS>
                    </RESPONSE>
                </RESULT>
            </MESSAGE>
            """.formatted(XMLMSG_VERSION, requestId, name, WO_VERSION, status);
    }

    private double parseDouble(String s) {
        if (s == null || s.isBlank()) return 0;
        try { return Double.parseDouble(s.trim().replace(',', '.')); } catch (Exception e) { return 0; }
    }
}
