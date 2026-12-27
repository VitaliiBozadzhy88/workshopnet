package com.workshopnet.protocol;

import com.workshopnet.model.*;

import org.w3c.dom.*;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Parses Workshop-Net XML responses according to the XMLMSG protocol.
 */
public class WorkshopNetXmlParser {

    public List<Order> parseOrderList(String xml) {
        List<Order> orders = new ArrayList<>();
        try {
            Document doc = parseXml(xml);
            NodeList orderNodes = doc.getElementsByTagName("ORDER");
            for (int i = 0; i < orderNodes.getLength(); i++) {
                orders.add(parseOrderElement((Element) orderNodes.item(i)));
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse order list XML", e);
        }
        return orders;
    }

    public Order parseSingleOrder(String xml) {
        List<Order> orders = parseOrderList(xml);
        return orders.isEmpty() ? null : orders.getFirst();
    }

    /** Returns "Error CODE: message" when the response carries an ERROR, else null. */
    public String parseError(String xml) {
        try {
            Document doc = parseXml(xml);
            NodeList errors = doc.getElementsByTagName("ERROR");
            if (errors.getLength() > 0) {
                Element errorEl = (Element) errors.item(0);
                String code = errorEl.getAttribute("CODE");
                String message = getElementText(errorEl, "MESSAGE");
                if (message == null) message = errorEl.getTextContent().trim();
                return "Error " + code + ": " + message;
            }
        } catch (Exception e) {
            return "Parse error: " + e.getMessage();
        }
        return null;
    }

    /** Attribute of the ERROR element (e.g. CODE, STARTED_BY), or null. */
    public String errorAttribute(String xml, String name) {
        try {
            NodeList errors = parseXml(xml).getElementsByTagName("ERROR");
            if (errors.getLength() == 0) return null;
            String v = ((Element) errors.item(0)).getAttribute(name);
            return v.isEmpty() ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

    public String getResponseName(String xml) {
        try {
            NodeList responses = parseXml(xml).getElementsByTagName("RESPONSE");
            if (responses.getLength() > 0) return ((Element) responses.item(0)).getAttribute("NAME");
        } catch (Exception ignored) {}
        return null;
    }

    /** Events of a GetEvents response. */
    public List<NetEvent> parseEvents(String xml) {
        List<NetEvent> out = new ArrayList<>();
        try {
            NodeList list = parseXml(xml).getElementsByTagName("EVENT");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                out.add(new NetEvent(parseLong(e.getAttribute("SEQ")), e.getAttribute("TIME"), e.getAttribute("TYPE"),
                        emptyToNull(e.getAttribute("ORDER_NO")), (int) parseLong(e.getAttribute("POSITION")),
                        emptyToNull(e.getAttribute("DID")), emptyToNull(e.getAttribute("DLOC")), e.getTextContent().trim()));
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse events", e);
        }
        return out;
    }

    /** LAST attribute of a GetEvents DATA element (newest event number). */
    public long parseLastEvent(String xml) {
        try {
            NodeList data = parseXml(xml).getElementsByTagName("DATA");
            if (data.getLength() > 0) {
                Element d = (Element) data.item(0);
                String v = d.hasAttribute("LAST") ? d.getAttribute("LAST") : d.getAttribute("LAST_EVENT");
                return parseLong(v);
            }
        } catch (Exception ignored) {}
        return 0;
    }

    private TestResult result(Element e) {
        return new TestResult(parseLong(e.getAttribute("ID")), e.getAttribute("TIME"), e.getAttribute("ORDER_NO"),
                (int) parseLong(e.getAttribute("POSITION")), e.getAttribute("DID"), e.getAttribute("DLOC"),
                e.getAttribute("RESULT"), e.getTextContent().trim(), emptyToNull(e.getAttribute("TECHNICIAN")),
                (int) parseLong(e.getAttribute("NVALUES")), (int) parseLong(e.getAttribute("NBAD")));
    }

    public List<TestResult> parseResults(String xml) {
        List<TestResult> out = new ArrayList<>();
        try {
            NodeList list = parseXml(xml).getElementsByTagName("TEST_RESULT");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                out.add(result(e));
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse results", e);
        }
        return out;
    }

    public List<StationInfo> parseStations(String xml) {
        List<StationInfo> out = new ArrayList<>();
        try {
            NodeList list = parseXml(xml).getElementsByTagName("STATION");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                out.add(new StationInfo(e.getAttribute("DLOC"), emptyToNull(e.getAttribute("DID")), e.getAttribute("INFO"),
                        parseLong(e.getAttribute("LAST_SEEN")), Boolean.parseBoolean(e.getAttribute("ONLINE")),
                        emptyToNull(e.getAttribute("BUSY_ORDER")), (int) parseLong(e.getAttribute("BUSY_POSITION")),
                        emptyToNull(e.getAttribute("BUSY_DID")), emptyToNull(e.getAttribute("BUSY_SINCE"))));
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse stations", e);
        }
        return out;
    }

    /** Parses a GetDossier response. */
    public Dossier parseDossier(String xml) {
        try {
            Document doc = parseXml(xml);
            Element data = (Element) doc.getElementsByTagName("DATA").item(0);
            Order order = null;
            java.util.Map<String, String> vehicle = new java.util.LinkedHashMap<>();
            List<String> equipment = new ArrayList<>();
            java.util.Map<String, String> customer = new java.util.LinkedHashMap<>();
            List<java.util.Map<String, String>> custVehicles = new ArrayList<>();
            List<java.util.Map<String, String>> owners = new ArrayList<>();
            List<java.util.Map<String, String>> comments = new ArrayList<>();
            List<Order> history = new ArrayList<>();
            List<TestResult> results = new ArrayList<>();
            List<NetEvent> events = new ArrayList<>();
            NodeList kids = data.getChildNodes();
            for (int i = 0; i < kids.getLength(); i++) {
                if (!(kids.item(i) instanceof Element e)) continue;
                switch (e.getTagName()) {
                    case "ORDER" -> order = parseOrderElement(e);
                    case "VEHICLE" -> {
                        vehicle = attrs(e);
                        NodeList items = e.getElementsByTagName("ITEM");
                        for (int k = 0; k < items.getLength(); k++) equipment.add(items.item(k).getTextContent().trim());
                    }
                    case "CUSTOMER" -> {
                        customer = attrs(e);
                        NodeList cv = e.getElementsByTagName("CUSTOMER_VEHICLE");
                        for (int k = 0; k < cv.getLength(); k++) custVehicles.add(attrs((Element) cv.item(k)));
                    }
                    case "OWNER" -> owners.add(attrs(e));
                    case "COMMENT" -> {
                        java.util.Map<String, String> m = attrs(e);
                        m.put("TEXT", e.getTextContent().trim());
                        comments.add(m);
                    }
                    case "HISTORY" -> {
                        NodeList os = e.getChildNodes();
                        for (int k = 0; k < os.getLength(); k++) {
                            if (os.item(k) instanceof Element oe && oe.getTagName().equals("ORDER")) history.add(parseOrderElement(oe));
                        }
                    }
                    case "TEST_RESULT" -> results.add(result(e));
                    case "EVENT" -> events.add(new NetEvent(parseLong(e.getAttribute("SEQ")), e.getAttribute("TIME"), e.getAttribute("TYPE"),
                            emptyToNull(e.getAttribute("ORDER_NO")), (int) parseLong(e.getAttribute("POSITION")),
                            emptyToNull(e.getAttribute("DID")), emptyToNull(e.getAttribute("DLOC")), e.getTextContent().trim()));
                    default -> { }
                }
            }
            return new Dossier(order, vehicle, equipment, customer, custVehicles, owners, comments, history, results, events);
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse dossier", e);
        }
    }

    private static java.util.Map<String, String> attrs(Element e) {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        NamedNodeMap a = e.getAttributes();
        for (int i = 0; i < a.getLength(); i++) m.put(a.item(i).getNodeName(), a.item(i).getNodeValue());
        return m;
    }

    // --- Internal parsing ---

    private Order parseOrderElement(Element orderEl) {
        Order order = new Order();
        order.setBrandId(orderEl.getAttribute("BRAND_ID"));
        order.setCountryCode(orderEl.getAttribute("COUNTRY_CODE"));
        order.setDealer(orderEl.getAttribute("DEALER"));
        order.setRegion(orderEl.getAttribute("REGION"));
        order.setOid(orderEl.getAttribute("OID"));
        order.setOrderNo(getElementText(orderEl, "ORDER_NO"));

        Element typeEl = getFirstElement(orderEl, "ORDER_TYPE");
        if (typeEl != null) order.setOrderType(OrderType.fromCode(typeEl.getTextContent().trim()));

        order.setStatus(OrderStatus.fromString(getElementText(orderEl, "ORDER_STATUS")));

        String dateStr = getElementText(orderEl, "DATE");
        if (dateStr != null && !dateStr.isEmpty()) {
            try { order.setDate(LocalDate.parse(dateStr)); } catch (Exception ignored) {}
        }

        order.setServiceAdvisor(getElementText(orderEl, "SERVICE_ADVISOR"));

        Element custRefEl = getFirstElement(orderEl, "CUSTOMER_REF");
        if (custRefEl != null) order.setCustomerRef(custRefEl.getTextContent().trim());

        Element vehRefEl = getFirstElement(orderEl, "VEHICLE_REF");
        if (vehRefEl != null) order.setVehicleRef(vehRefEl.getTextContent().trim());

        Element valueEl = getFirstElement(orderEl, "ORDER_VALUE");
        if (valueEl != null) order.setOrderValue(parseOrderValue(valueEl));

        Element vehicleData = getFirstElement(orderEl, "VEHICLE_DATA");
        if (vehicleData != null) {
            order.setLicensePlate(getElementText(vehicleData, "LICENSE_PLATE"));
            order.setOwnerName(getElementText(vehicleData, "OWNER_NAME"));
            order.setVehicleModel(getElementText(vehicleData, "MODEL"));
        }

        NodeList posNodes = orderEl.getElementsByTagName("ORDER_POSITION");
        for (int i = 0; i < posNodes.getLength(); i++) {
            order.addPosition(parseOrderPosition((Element) posNodes.item(i)));
        }
        return order;
    }

    private OrderValue parseOrderValue(Element valueEl) {
        OrderValue ov = new OrderValue();
        Element amountEl = getFirstElement(valueEl, "AMOUNT");
        if (amountEl != null) {
            if (!amountEl.getAttribute("CURRENCY").isEmpty()) ov.setCurrency(amountEl.getAttribute("CURRENCY"));
            ov.setGrossAmount(parseDouble(amountEl.getTextContent()));
        }
        Element taxEl = getFirstElement(valueEl, "TAX_AMOUNT");
        if (taxEl != null) {
            ov.setTaxAmount(parseDouble(taxEl.getTextContent()));
            ov.setTaxCode(taxEl.getAttribute("TAXCODE"));
        }
        Element wagesEl = getFirstElement(valueEl, "WAGES_AMOUNT");
        if (wagesEl != null) ov.setWagesAmount(parseDouble(wagesEl.getTextContent()));
        Element matEl = getFirstElement(valueEl, "MATERIAL_AMOUNT");
        if (matEl != null) ov.setMaterialAmount(parseDouble(matEl.getTextContent()));
        Element agencyEl = getFirstElement(valueEl, "AGENCY_GOODS_AMOUNT");
        if (agencyEl != null) ov.setAgencyGoodsAmount(parseDouble(agencyEl.getTextContent()));
        return ov;
    }

    private OrderPosition parseOrderPosition(Element posEl) {
        OrderPosition pos = new OrderPosition();
        String posNum = posEl.getAttribute("POSITION");
        if (posNum != null && !posNum.isEmpty()) pos.setPositionNumber(Integer.parseInt(posNum));
        pos.setDId(posEl.getAttribute("DID"));
        pos.setServiceType(ServiceType.fromDId(pos.getDId()));
        pos.setDescription(getElementText(posEl, "DESCRIPTION"));
        String statusStr = getElementText(posEl, "STATUS");
        if (statusStr != null) pos.setStatus(OrderStatus.fromString(statusStr));
        pos.setResult(getElementText(posEl, "RESULT"));
        pos.setStartedBy(getElementText(posEl, "STARTED_BY"));
        pos.setStartedAt(getElementText(posEl, "STARTED_AT"));
        pos.setFinishedAt(getElementText(posEl, "FINISHED_AT"));
        pos.setAssignedTo(getElementText(posEl, "ASSIGNED_TO"));
        return pos;
    }

    // --- DOM helpers ---

    private Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new ByteArrayInputStream(xml.trim().getBytes(StandardCharsets.UTF_8)));
    }

    private Element getFirstElement(Element parent, String tagName) {
        NodeList list = parent.getElementsByTagName(tagName);
        return list.getLength() > 0 ? (Element) list.item(0) : null;
    }

    private String getElementText(Element parent, String tagName) {
        Element el = getFirstElement(parent, tagName);
        return el != null ? el.getTextContent().trim() : null;
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private static long parseLong(String s) {
        if (s == null || s.isBlank()) return 0;
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private double parseDouble(String s) {
        if (s == null || s.isBlank()) return 0.0;
        try { return Double.parseDouble(s.trim().replace(',', '.')); } catch (NumberFormatException e) { return 0.0; }
    }
}
