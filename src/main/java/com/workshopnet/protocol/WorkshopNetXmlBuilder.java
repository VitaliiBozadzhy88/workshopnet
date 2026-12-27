package com.workshopnet.protocol;

import com.workshopnet.model.*;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import java.io.StringWriter;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Builds Workshop-Net XML messages according to the XMLMSG DTD 1.4.0.0 protocol.
 */
public class WorkshopNetXmlBuilder {

    private static final String XMLMSG_VERSION = "1.4.0.0";
    private static final String WORKSHOP_ORDER_VERSION = "1.4.1.0";
    private static final String DTD_XMLMSG = "XMLMSG";
    private static final String DTD_WORKSHOP_ORDER = "WorkshopOrder";
    private static final AtomicLong SEQ = new AtomicLong();

    private final ConnectionConfig config;

    public WorkshopNetXmlBuilder(ConnectionConfig config) {
        this.config = config;
    }

    public String buildListOrderRequest() {
        return buildRequest("ListOrder", doc -> { });
    }

    /** Open orders plus those changed in the last two days (station work lists). */
    public String buildListOpenOrdersRequest() {
        return buildRequest("ListOrder", doc -> { }, new String[]{"OPEN_ONLY", "1"});
    }

    public String buildGetOrderRequest(String orderNo) {
        return buildRequest("GetOrder", doc -> { }, new String[]{"ORDER_NO", orderNo});
    }

    public String buildGetVehicleRequest(String vin) {
        return buildRequest("GetVehicle", doc -> { }, new String[]{"VIN", vin});
    }

    public String buildSearchByPlateRequest(String plate) {
        return buildRequest("SearchOrder", doc -> { }, new String[]{"LICENSE_PLATE", plate});
    }

    public String buildSearchRequest(String query) {
        return buildRequest("SearchOrder", doc -> { }, new String[]{"QUERY", query});
    }

    public String buildCreateOrderRequest(Order order) {
        return buildCreateOrderRequest(order, null);
    }

    /**
     * Build a CreateOrder request with positions. {@code targetDLoc} limits the order to one
     * station; null or "ALL" offers it to every matching station.
     */
    public String buildCreateOrderRequest(Order order, String targetDLoc) {
        try {
            Document doc = createDocument();
            Element message = createMessageElement(doc);
            Element command = doc.createElement("COMMAND");
            message.appendChild(command);

            Element request = doc.createElement("REQUEST");
            request.setAttribute("NAME", "CreateOrder");
            request.setAttribute("DTD", DTD_WORKSHOP_ORDER);
            request.setAttribute("VERSION", WORKSHOP_ORDER_VERSION);
            request.setAttribute("ID", generateRequestId());
            command.appendChild(request);

            addParam(doc, request, "COUNTRY_CODE", config.getCountryCode());
            addParam(doc, request, "BRAND_ID", config.getBrandId());
            addParam(doc, request, "DEALER", config.getDealer());
            addParam(doc, request, "DLOC", config.getDLoc());
            if (targetDLoc != null && !targetDLoc.isBlank()) addParam(doc, request, "TARGET_DLOC", targetDLoc);

            Element data = doc.createElement("DATA");
            request.appendChild(data);

            Element orderEl = doc.createElement("ORDER");
            orderEl.setAttribute("BRAND_ID", config.getBrandId());
            orderEl.setAttribute("COUNTRY_CODE", config.getCountryCode());
            orderEl.setAttribute("DEALER", config.getDealer());
            orderEl.setAttribute("REGION", " ");
            data.appendChild(orderEl);

            addElement(doc, orderEl, "ORDER_NO", order.getOrderNo());

            Element orderTypeEl = doc.createElement("ORDER_TYPE");
            OrderType ot = order.getOrderType() != null ? order.getOrderType() : OrderType.NORMAL;
            orderTypeEl.setAttribute("ACTION", ot.getAction());
            orderTypeEl.setAttribute("TYPE", ot.getType());
            orderTypeEl.setTextContent(ot.getCode());
            orderEl.appendChild(orderTypeEl);

            addElement(doc, orderEl, "ORDER_STATUS", order.getStatus().getLabel());
            addElement(doc, orderEl, "DATE", order.getDate().format(DateTimeFormatter.ISO_LOCAL_DATE));
            if (order.getServiceAdvisor() != null) addElement(doc, orderEl, "SERVICE_ADVISOR", order.getServiceAdvisor());

            if (order.getCustomerRef() != null) {
                Element custRef = doc.createElement("CUSTOMER_REF");
                custRef.setAttribute("COUNTRY_CODE", config.getCountryCode());
                custRef.setAttribute("DEALER", config.getDealer());
                custRef.setAttribute("REGION", " ");
                custRef.setTextContent(order.getCustomerRef());
                orderEl.appendChild(custRef);
            }

            if (order.getVehicleRef() != null) {
                Element vehRef = doc.createElement("VEHICLE_REF");
                vehRef.setAttribute("COUNTRY_CODE", config.getCountryCode());
                vehRef.setAttribute("DEALER", config.getDealer());
                vehRef.setAttribute("ORIGIN", "DMS");
                vehRef.setAttribute("REGION", " ");
                vehRef.setTextContent(order.getVehicleRef());
                orderEl.appendChild(vehRef);
            }

            if (order.getLicensePlate() != null || order.getOwnerName() != null || order.getVehicleModel() != null) {
                Element vd = doc.createElement("VEHICLE_DATA");
                addElement(doc, vd, "LICENSE_PLATE", blankToNull(order.getLicensePlate()));
                addElement(doc, vd, "OWNER_NAME", blankToNull(order.getOwnerName()));
                addElement(doc, vd, "MODEL", blankToNull(order.getVehicleModel()));
                orderEl.appendChild(vd);
            }

            if (order.getOrderValue() != null && order.getOrderValue().getGrossAmount() > 0) {
                Element value = doc.createElement("ORDER_VALUE");
                Element amount = doc.createElement("AMOUNT");
                amount.setAttribute("CURRENCY", order.getOrderValue().getCurrency());
                amount.setAttribute("TYPE", "GROSS");
                amount.setTextContent(String.format(Locale.US, "%.2f", order.getOrderValue().getGrossAmount()));
                value.appendChild(amount);
                orderEl.appendChild(value);
            }

            for (OrderPosition pos : order.getPositions()) {
                Element posEl = doc.createElement("ORDER_POSITION");
                posEl.setAttribute("POSITION", String.valueOf(pos.getPositionNumber()));
                posEl.setAttribute("DID", pos.getDId());
                addElement(doc, posEl, "DESCRIPTION", pos.getDescription());
                addElement(doc, posEl, "STATUS", pos.getStatus().getLabel());
                orderEl.appendChild(posEl);
            }

            return documentToString(doc);
        } catch (Exception e) {
            throw new RuntimeException("Failed to build CreateOrder XML", e);
        }
    }

    public String buildUpdateOrderStatusRequest(String orderNo, int position, OrderStatus newStatus) {
        return buildRequest("UpdateOrderStatus", doc -> { },
                new String[]{"ORDER_NO", orderNo},
                new String[]{"POSITION", String.valueOf(position)},
                new String[]{"STATUS", newStatus.getLabel()},
                new String[]{"DLOC", config.getDLoc()});
    }

    /** Gives a position held by {@code ownerDLoc} back to the queue (status New, owner cleared). */
    public String buildReleaseRequest(String orderNo, int position, String ownerDLoc) {
        return buildRequest("UpdateOrderStatus", doc -> { },
                new String[]{"ORDER_NO", orderNo},
                new String[]{"POSITION", String.valueOf(position)},
                new String[]{"STATUS", "New"},
                new String[]{"DLOC", ownerDLoc});
    }

    /** Takes a position into work for this DLoc (first station wins). */
    public String buildClaimRequest(String orderNo, int position) {
        return buildUpdateOrderStatusRequest(orderNo, position, OrderStatus.ACTIVE);
    }

    public String buildStartOrderRequest(String orderNo, int position, String targetDLoc) {
        return buildRequest("StartOrder", doc -> { },
                new String[]{"ORDER_NO", orderNo},
                new String[]{"POSITION", String.valueOf(position)},
                new String[]{"TARGET_DLOC", targetDLoc == null || targetDLoc.isBlank() ? "ALL" : targetDLoc});
    }

    public String buildGetEventsRequest(long since, long waitMs, int limit) {
        return buildRequest("GetEvents", doc -> { },
                new String[]{"SINCE", String.valueOf(since)},
                new String[]{"WAIT", String.valueOf(waitMs)},
                new String[]{"LIMIT", String.valueOf(limit)});
    }

    public String buildGetDossierRequest(String orderNo, String vin) {
        return buildRequest("GetDossier", doc -> { },
                new String[]{"ORDER_NO", orderNo},
                new String[]{"VIN", vin});
    }

    public String buildOrderEventsRequest(String orderNo) {
        return buildRequest("GetEvents", doc -> { },
                new String[]{"SINCE", "-1"},
                new String[]{"ORDER_NO", orderNo});
    }

    public String buildAddCommentRequest(String customerRef, String vin, String orderNo, String author, String text) {
        return buildRequest("AddComment", doc -> { },
                new String[]{"CUSTOMER_REF", customerRef},
                new String[]{"VIN", vin},
                new String[]{"ORDER_NO", orderNo},
                new String[]{"AUTHOR", author},
                new String[]{"TEXT", text});
    }

    public String buildListResultsRequest(int limit) {
        return buildRequest("ListResults", doc -> { }, new String[]{"LIMIT", String.valueOf(limit)});
    }

    public String buildGetResultRequest(long id) {
        return buildRequest("GetResult", doc -> { }, new String[]{"ID", String.valueOf(id)});
    }

    public String buildListEquipmentRequest() {
        return buildRequest("ListEquipment", doc -> { });
    }

    public String buildServiceLoginRequest(String dId, String info) {
        return buildRequest("ServiceLogin", doc -> { },
                new String[]{"DID", dId},
                new String[]{"DLOC", config.getDLoc()},
                new String[]{"INFO", info == null ? "" : info});
    }

    public String buildServiceLogoutRequest(String dId) {
        return buildRequest("ServiceLogout", doc -> { },
                new String[]{"DID", dId},
                new String[]{"DLOC", config.getDLoc()});
    }

    // --- Internal helpers ---

    private String buildRequest(String requestName, DocumentCallback callback, String[]... extraParams) {
        try {
            Document doc = createDocument();
            Element message = createMessageElement(doc);
            Element command = doc.createElement("COMMAND");
            message.appendChild(command);

            Element request = doc.createElement("REQUEST");
            request.setAttribute("NAME", requestName);
            request.setAttribute("DTD", DTD_WORKSHOP_ORDER);
            request.setAttribute("VERSION", WORKSHOP_ORDER_VERSION);
            request.setAttribute("ID", generateRequestId());
            command.appendChild(request);

            addParam(doc, request, "COUNTRY_CODE", config.getCountryCode());
            addParam(doc, request, "BRAND_ID", config.getBrandId());
            addParam(doc, request, "DEALER", config.getDealer());

            for (String[] param : extraParams) {
                if (param.length == 2 && param[1] != null) addParam(doc, request, param[0], param[1]);
            }

            callback.apply(doc);
            return documentToString(doc);
        } catch (Exception e) {
            throw new RuntimeException("Failed to build " + requestName + " XML", e);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private Document createDocument() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.newDocument();
    }

    private Element createMessageElement(Document doc) {
        Element message = doc.createElement("MESSAGE");
        message.setAttribute("DTD", DTD_XMLMSG);
        message.setAttribute("VERSION", XMLMSG_VERSION);
        doc.appendChild(message);
        return message;
    }

    private void addParam(Document doc, Element parent, String name, String value) {
        Element param = doc.createElement("PARAM");
        param.setAttribute("NAME", name);
        param.setAttribute("VALUE", value);
        parent.appendChild(param);
    }

    private void addElement(Document doc, Element parent, String name, String value) {
        if (value != null) {
            Element el = doc.createElement(name);
            el.setTextContent(value);
            parent.appendChild(el);
        }
    }

    private String generateRequestId() {
        return java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + String.format("%03d", SEQ.incrementAndGet() % 1000);
    }

    private String documentToString(Document doc) throws Exception {
        TransformerFactory tf = TransformerFactory.newInstance();
        Transformer transformer = tf.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
        StringWriter writer = new StringWriter();
        transformer.transform(new DOMSource(doc), new StreamResult(writer));
        return writer.toString();
    }

    @FunctionalInterface
    private interface DocumentCallback {
        void apply(Document doc) throws Exception;
    }
}
