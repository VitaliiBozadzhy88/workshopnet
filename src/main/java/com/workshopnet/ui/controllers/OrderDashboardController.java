package com.workshopnet.ui.controllers;

import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Orders Dashboard: statistics (ECharts bar charts with period, date range and date sorting),
 * the paginated order table with work icons and the order detail panel.
 */
public class OrderDashboardController {

    private static final String[] STATUSES = {"New", "Active", "Interrupted", "Closed", "Cancelled"};

    private final LiveData live;
    private final Notifier notifier;
    private final Navigator nav;
    private final VBox view = new VBox(15);
    private final Label stats = Ui.muted("");
    private final PagedTable<Order> table;
    private final VBox detail = new VBox(10);
    private final ChartView dailyChart = new ChartView(300);
    private final ChartView worksChart = new ChartView(300);
    private final ToggleGroup period = new ToggleGroup();
    private final DatePicker fromPicker = new DatePicker();
    private final DatePicker toPicker = new DatePicker();
    private final ComboBox<String> sortBox = new ComboBox<>();
    private final ToggleGroup worksMode = new ToggleGroup();
    private boolean customRange;
    private boolean updatingPickers;
    private String selected;

    public OrderDashboardController(LiveData live, Notifier notifier, Navigator nav) {
        this.live = live;
        this.notifier = notifier;
        this.nav = nav;

        table = new PagedTable<>("Orders",
                PagedTable.Col.<Order>of("Status", o -> label(o.getStatus())).choices("New", "Active", "Interrupted", "Closed", "Finished", "Cancelled")
                        .graphic(o -> Ui.statusLabel(label(o.getStatus()))).width(105),
                PagedTable.Col.<Order>of("Order #", Order::getOrderNo).width(95),
                PagedTable.Col.<Order>of("Plate", o -> Ui.nz(o.getLicensePlate())).width(100),
                PagedTable.Col.<Order>of("Owner", o -> Ui.nz(o.getOwnerName())).width(140).grow(),
                PagedTable.Col.<Order>of("Type", o -> Ui.typeWord(o.getOrderType())).choices("Normal", "Warranty", "Offer", "New equipment").width(95),
                PagedTable.Col.<Order>of("Works", OrderDashboardController::worksText).graphic(this::worksCell).noSort().width(225),
                PagedTable.Col.<Order>of("Progress", o -> Ui.done(o) + "/" + o.getPositions().size()).graphic(Ui::progress)
                        .sortBy(Comparator.comparingDouble(o -> o.getPositions().isEmpty() ? 0 : Ui.done(o) / (double) o.getPositions().size()))
                        .noFilter().width(100),
                PagedTable.Col.<Order>of("Taken by", Ui::takenBy).graphic(this::takenByCell).width(125),
                PagedTable.Col.<Order>of("Date", o -> o.getDate() == null ? "" : o.getDate().toString())
                        .sortBy(Comparator.comparing(o -> o.getDate() == null ? LocalDate.MIN : o.getDate())).width(100),
                PagedTable.Col.<Order>of("Amount", Ui::money).sortBy(Comparator.comparingDouble(Ui::amount)).right().noFilter().width(100));
        table.setKey(Order::getOrderNo);
        table.sortBy(8, false);
        table.setOnSelect(o -> { selected = o.getOrderNo(); showDetail(o); });
        table.setOnOpen(o -> OrderDossierDialog.showOrder(o.getOrderNo(), live, notifier));
        table.searchField().setPromptText("Search by order #, VIN, plate, owner...");

        buildView();
        live.onOrders(Ui.whenShown(view, this::refresh));
        live.onStations(Ui.whenShown(view, () -> live.order(selected).ifPresent(this::showDetail)));
        refresh();
    }

    private static String label(OrderStatus s) { return s == null ? "New" : s.getLabel(); }

    private static String worksText(Order o) {
        return o.getPositions().stream().map(p -> Icons.name(p.getDId()) + " " + p.getDId()).collect(Collectors.joining(" "));
    }

    private Node worksCell(Order o) {
        HBox f = new HBox(5);
        f.setAlignment(Pos.CENTER_LEFT);
        List<OrderPosition> ps = o.getPositions();
        int max = ps.size() > 6 ? 5 : 6;
        for (int i = 0; i < Math.min(max, ps.size()); i++) {
            OrderPosition p = ps.get(i);
            f.getChildren().add(Icons.tile(p.getDId(), label(p.getStatus()), 30,
                    "Position " + p.getPositionNumber() + (p.getStartedBy() != null ? " · station " + p.getStartedBy() : "")));
        }
        if (ps.size() > max) {
            Label more = new Label("+" + (ps.size() - max));
            more.getStyleClass().add("more-chip");
            more.setMinWidth(Region.USE_PREF_SIZE);
            Tooltip.install(more, Ui.tip(ps.subList(max, ps.size()).stream()
                    .map(x -> Icons.name(x.getDId()) + " · " + label(x.getStatus())).collect(Collectors.joining("\n"))));
            f.getChildren().add(more);
        }
        return f;
    }

    private Node takenByCell(Order o) {
        Ui.Worker w = Ui.worker(o);
        if (w == null) return Ui.muted("—");
        String model = live.equipment(w.dLoc()).map(EquipmentEntry::model).orElse("");
        String tip = w.dLoc() + (model.isEmpty() ? "" : " · " + model) + (w.active() ? " · in work since " + Ui.nz(w.since())
                : " · done " + Ui.nz(w.finished()));
        Label name = new Label(w.dLoc());
        Label state = Ui.muted(w.active() ? "in work" : "done");
        state.setStyle("-fx-font-size: 10px; -fx-text-fill: " + Ui.statusColor(w.active() ? "Active" : "Closed") + ";");
        HBox h = new HBox(7, Icons.tile(stationDid(w.dLoc(), w.dId()), w.active() ? "Active" : "Closed", 30, tip), new VBox(0, name, state));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private String stationDid(String dLoc, String fallback) {
        return live.equipment(dLoc).map(EquipmentEntry::dId).orElse(fallback);
    }

    private void buildView() {
        view.setPadding(new Insets(5));

        HBox header = new HBox(15, Ui.title("Orders Dashboard"), Ui.spacer(), stats);
        header.setAlignment(Pos.CENTER_LEFT);

        // --- statistics
        HBox controls = new HBox(10);
        controls.setAlignment(Pos.CENTER_LEFT);
        HBox toggles = new HBox(0);
        toggles.getStyleClass().add("segmented");
        for (String p : List.of("Today", "7 days", "14 days", "30 days", "All")) {
            ToggleButton b = new ToggleButton(p);
            b.setToggleGroup(period);
            b.setUserData(p);
            toggles.getChildren().add(b);
            if (p.equals("30 days")) b.setSelected(true);
        }
        period.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) { a.setSelected(true); return; }
            customRange = false;
            updateCharts();
        });
        fromPicker.setPrefWidth(140);
        toPicker.setPrefWidth(140);
        fromPicker.valueProperty().addListener((o, a, b) -> onPicker());
        toPicker.valueProperty().addListener((o, a, b) -> onPicker());
        sortBox.getItems().addAll("Oldest first", "Newest first");
        sortBox.setValue("Oldest first");
        sortBox.setOnAction(e -> updateCharts());
        controls.getChildren().addAll(Ui.muted("Period:"), toggles, sep(), Ui.muted("From"), fromPicker, Ui.muted("To"), toPicker,
                sep(), Ui.muted("Sort by date"), sortBox);

        VBox dailyBox = Ui.panel(Ui.section("Orders per day by status"), dailyChart);
        HBox wm = new HBox(0);
        wm.getStyleClass().add("segmented");
        for (String[] m : new String[][]{{"By work", "work"}, {"By station", "station"}}) {
            ToggleButton b = new ToggleButton(m[0]);
            b.setToggleGroup(worksMode);
            b.setUserData(m[1]);
            b.setStyle("-fx-font-size: 11px; -fx-padding: 2 8 2 8;");
            wm.getChildren().add(b);
            if (m[1].equals("work")) b.setSelected(true);
        }
        worksMode.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) { a.setSelected(true); return; }
            updateCharts();
        });
        HBox worksHead = new HBox(8, Ui.section("Work positions"), Ui.spacer(), wm);
        worksHead.setAlignment(Pos.CENTER_LEFT);
        VBox worksBox = Ui.panel(worksHead, worksChart);
        HBox charts = new HBox(15, dailyBox, worksBox);
        HBox.setHgrow(dailyBox, Priority.ALWAYS);
        dailyBox.setPrefWidth(640);
        worksBox.setPrefWidth(460);
        worksBox.setMinWidth(380);
        VBox statsBox = new VBox(12, controls, charts);
        statsBox.setPadding(new Insets(12));
        TitledPane statsPane = new TitledPane("Statistics", statsBox);
        statsPane.setExpanded(true);

        // --- table + detail
        detail.getStyleClass().add("detail-panel");
        detail.setPadding(new Insets(14));
        detail.getChildren().add(Ui.muted("Select an order to view details — click opens the full dossier"));
        VBox main = new VBox(15, table, detail);

        view.getChildren().addAll(header, statsPane, main);
    }

    private static Separator sep() {
        Separator s = new Separator(javafx.geometry.Orientation.VERTICAL);
        s.setPrefHeight(24);
        return s;
    }

    private void onPicker() {
        if (updatingPickers) return;
        if (fromPicker.getValue() != null && toPicker.getValue() != null) {
            customRange = true;
            if (period.getSelectedToggle() != null) {
                updatingPickers = true;
                period.getSelectedToggle().setSelected(false);
                updatingPickers = false;
            }
            updateCharts();
        }
    }

    public void select(String orderNo) {
        selected = orderNo;
        table.searchField().clear();
        table.select(orderNo);
        live.order(orderNo).ifPresent(this::showDetail);
    }

    private void refresh() {
        List<Order> orders = live.orders();
        table.setItems(orders);
        Map<OrderStatus, Long> c = orders.stream().collect(Collectors.groupingBy(o -> o.getStatus() == null ? OrderStatus.NEW : o.getStatus(), Collectors.counting()));
        stats.setText("Total: " + orders.size() + " | Active: " + c.getOrDefault(OrderStatus.ACTIVE, 0L)
                + " | New: " + c.getOrDefault(OrderStatus.NEW, 0L) + " | Interrupted: " + c.getOrDefault(OrderStatus.INTERRUPTED, 0L)
                + " | Closed: " + (c.getOrDefault(OrderStatus.CLOSED, 0L) + c.getOrDefault(OrderStatus.FINISHED, 0L))
                + " | Cancelled: " + c.getOrDefault(OrderStatus.CANCELLED, 0L));
        if (selected == null && !orders.isEmpty()) selected = table.filteredItems().isEmpty() ? null : table.filteredItems().getFirst().getOrderNo();
        if (selected != null) {
            table.select(selected);
            live.order(selected).ifPresent(this::showDetail);
        }
        updateCharts();
    }

    // --- charts

    private void updateCharts() {
        List<Order> orders = live.orders();
        List<LocalDate> days;
        LocalDate today = LocalDate.now();
        String p = period.getSelectedToggle() == null ? null : (String) period.getSelectedToggle().getUserData();
        if (customRange && fromPicker.getValue() != null && toPicker.getValue() != null) {
            days = range(fromPicker.getValue(), toPicker.getValue());
        } else if (p == null || "All".equals(p)) {
            days = orders.stream().map(Order::getDate).filter(Objects::nonNull).distinct().sorted().toList();
        } else {
            int n = switch (p) { case "Today" -> 1; case "7 days" -> 7; case "14 days" -> 14; default -> 30; };
            days = range(today.minusDays(n - 1), today);
        }
        if (!customRange) {
            updatingPickers = true;
            fromPicker.setValue(days.isEmpty() ? today : days.getFirst());
            toPicker.setValue(days.isEmpty() ? today : days.getLast());
            updatingPickers = false;
        }
        Set<LocalDate> inRange = new HashSet<>(days);
        List<LocalDate> axis = new ArrayList<>(days);
        if ("Newest first".equals(sortBox.getValue())) Collections.reverse(axis);

        Map<LocalDate, Map<String, Integer>> byDay = new HashMap<>();
        for (Order o : orders) {
            if (o.getDate() == null || !inRange.contains(o.getDate())) continue;
            String s = label(o.getStatus());
            if ("Finished".equals(s)) s = "Closed";
            byDay.computeIfAbsent(o.getDate(), k -> new HashMap<>()).merge(s, 1, Integer::sum);
        }

        StringBuilder x = new StringBuilder("[");
        for (int i = 0; i < axis.size(); i++) x.append(i > 0 ? "," : "").append(ChartView.js(axis.get(i).toString()));
        x.append("]");
        StringBuilder series = new StringBuilder("[");
        for (int si = 0; si < STATUSES.length; si++) {
            String s = STATUSES[si];
            series.append(si > 0 ? "," : "").append("{name:").append(ChartView.js(s))
                    .append(",type:'bar',stack:'s',barMaxWidth:28,emphasis:{focus:'series'},itemStyle:{borderRadius:1,color:'")
                    .append(Ui.statusColor(s)).append("'},data:[");
            for (int i = 0; i < axis.size(); i++) {
                series.append(i > 0 ? "," : "").append(byDay.getOrDefault(axis.get(i), Map.of()).getOrDefault(s, 0));
            }
            series.append("]}");
        }
        series.append("]");
        String axisStyle = "axisLine:{lineStyle:{color:'#4C566A'}},axisLabel:{color:'#D8DEE9',fontSize:11},splitLine:{lineStyle:{color:'#3B4252'}}";
        String tooltip = "tooltip:{trigger:'axis',axisPointer:{type:'shadow'},backgroundColor:'#3B4252',borderColor:'#4C566A',textStyle:{color:'#ECEFF4'}}";
        dailyChart.setOption("{backgroundColor:'transparent',grid:{left:34,right:10,top:34,bottom:26},"
                + "legend:{top:0,left:0,icon:'circle',itemWidth:9,textStyle:{color:'#D8DEE9'}}," + tooltip + ","
                + "xAxis:{type:'category',data:" + x + "," + axisStyle + "},"
                + "yAxis:{type:'value',minInterval:1," + axisStyle + "},series:" + series + "}");

        renderWorks(orders, inRange, axisStyle);
    }

    /** Work positions per device type (or per station): one colour per device, icon in the axis, status split in the tooltip. */
    private void renderWorks(List<Order> orders, Set<LocalDate> inRange, String axisStyle) {
        boolean byStation = "station".equals(worksMode.getSelectedToggle() == null ? null : worksMode.getSelectedToggle().getUserData());
        Map<String, Map<String, Integer>> split = new LinkedHashMap<>();
        Map<String, String> did = new HashMap<>();
        for (Order o : orders) {
            if (o.getDate() == null || !inRange.contains(o.getDate())) continue;
            for (OrderPosition pos : o.getPositions()) {
                String key;
                if (byStation) {
                    if (pos.getStartedBy() == null || pos.getStartedBy().isBlank()) continue;
                    key = pos.getStartedBy();
                    did.put(key, stationDid(key, pos.getDId()));
                } else {
                    key = pos.getDId() == null ? "UNKNOWN" : pos.getDId();
                    did.put(key, key);
                }
                String st = label(pos.getStatus());
                if ("Finished".equals(st)) st = "Closed";
                split.computeIfAbsent(key, k -> new LinkedHashMap<>()).merge(st, 1, Integer::sum);
            }
        }
        List<String> keys = split.keySet().stream()
                .sorted(Comparator.comparingInt((String k) -> split.get(k).values().stream().mapToInt(Integer::intValue).sum()))
                .collect(Collectors.toList());
        if (keys.size() > 10) keys = keys.subList(keys.size() - 10, keys.size());

        StringBuilder cats = new StringBuilder("[");
        StringBuilder data = new StringBuilder("[");
        StringBuilder rich = new StringBuilder("{n:{color:'#D8DEE9',fontSize:12,padding:[0,0,0,8],lineHeight:20}");
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i), d = did.get(k);
            String title = byStation ? k + " · " + live.equipment(k).map(EquipmentEntry::model).orElse(Icons.name(d)) : Icons.name(d);
            int total = split.get(k).values().stream().mapToInt(Integer::intValue).sum();
            String tip = "<b>" + esc(title) + "</b><br/><span style=\"color:#8C97A8\">" + esc(d) + "</span><br/>"
                    + Arrays.stream(STATUSES).filter(st -> split.get(k).containsKey(st))
                    .map(st -> "<span style=\"color:" + Ui.statusColor(st) + "\">\u25CF</span> " + st + ": <b>" + split.get(k).get(st) + "</b>")
                    .collect(Collectors.joining("<br/>")) + "<br/>Total: <b>" + total + "</b>";
            cats.append(i > 0 ? "," : "").append(ChartView.js(shorten(title)));
            data.append(i > 0 ? "," : "").append("{value:").append(total).append(",tip:").append(ChartView.js(tip))
                    .append(",itemStyle:{color:new echarts.graphic.LinearGradient(0,0,1,0,[{offset:0,color:'").append(DeviceColors.rgba(d, 0.55))
                    .append("'},{offset:1,color:'").append(DeviceColors.of(d)).append("'}]),borderRadius:[0,4,4,0]}}");
            rich.append(",i").append(i).append(":{height:18,width:18,align:'left',backgroundColor:{image:'").append(Icons.dataUri(d)).append("'}}");
        }
        cats.append("]");
        data.append("]");
        rich.append("}");
        String fmt = "function(v,i){return '{i'+i+'|}{n|'+v+'}';}";
        worksChart.setOption("{backgroundColor:'transparent',grid:{left:200,right:40,top:8,bottom:26,containLabel:false},"
                + "tooltip:{trigger:'item',backgroundColor:'#3B4252',borderColor:'#4C566A',textStyle:{color:'#ECEFF4'},formatter:function(p){return p.data.tip;}},"
                + "xAxis:{type:'value',minInterval:1," + axisStyle + "},"
                + "yAxis:{type:'category',data:" + cats + ",axisLine:{lineStyle:{color:'#4C566A'}},axisTick:{show:false},"
                + "axisLabel:{interval:0,align:'left',margin:192,formatter:" + fmt + ",rich:" + rich + "}},"
                + "series:[{type:'bar',barWidth:12,label:{show:true,position:'right',color:'#ECEFF4',fontSize:11,fontWeight:'bold'},data:" + data + "}]}");
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String shorten(String s) {
        return s.length() > 24 ? s.substring(0, 23) + "…" : s;
    }

    private static List<LocalDate> range(LocalDate a, LocalDate b) {
        if (b.isBefore(a)) { LocalDate t = a; a = b; b = t; }
        long n = Math.min(366, ChronoUnit.DAYS.between(a, b) + 1);
        List<LocalDate> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(a.plusDays(i));
        return out;
    }

    // --- detail panel

    private void showDetail(Order order) {
        detail.getChildren().clear();
        Label title = new Label("Order: " + order.getOrderNo());
        title.setStyle("-fx-font-size: 18px; -fx-font-weight: bold;");
        HBox head = new HBox(10, title, Ui.spacer(), Ui.badge(order.getStatus()));
        head.setAlignment(Pos.CENTER_LEFT);

        GridPane info = new GridPane();
        info.setHgap(10);
        info.setVgap(6);
        int r = 0;
        r = row(info, r, "VIN", order.getVehicleRef());
        r = row(info, r, "License Plate", order.getLicensePlate());
        r = row(info, r, "Owner", order.getOwnerName());
        r = row(info, r, "Vehicle", order.getVehicleModel());
        r = row(info, r, "Type", Ui.typeWord(order.getOrderType()));
        r = row(info, r, "Date", order.getDate() != null ? order.getDate().toString() : null);
        r = row(info, r, "Advisor", order.getServiceAdvisor());
        r = row(info, r, "Customer Ref", order.getCustomerRef());
        row(info, r, "Gross", Ui.money(order));

        VBox posBox = new VBox(6);
        for (OrderPosition p : order.getPositions()) {
            String st = label(p.getStatus());
            Label pl = new Label("Pos " + p.getPositionNumber() + " · " + Ui.nz(p.getDId()));
            pl.getStyleClass().add("mono");
            HBox stBox = Ui.statusLabel(st);
            HBox rowBox = new HBox(10, Icons.tile(p.getDId(), st, 30, p.getStartedBy() != null ? "Station " + p.getStartedBy() : null), pl, Ui.spacer(), stBox);
            rowBox.setAlignment(Pos.CENTER_LEFT);
            rowBox.setMinHeight(38);
            posBox.getChildren().add(rowBox);
        }
        ScrollPane posScroll = new ScrollPane(posBox);
        posScroll.setFitToWidth(true);
        posScroll.setPrefViewportHeight(Math.min(5, Math.max(1, order.getPositions().size())) * 44);
        posScroll.getStyleClass().add("bare-scroll");

        VBox taken = new VBox(6);
        Ui.Worker w = Ui.worker(order);
        if (w != null) {
            String model = live.equipment(w.dLoc()).map(EquipmentEntry::model).orElse("");
            Label who = new Label(w.dLoc() + (w.active() ? "  ·  in work" : "  ·  done"));
            who.setStyle("-fx-font-weight: bold; -fx-text-fill: " + Ui.statusColor(w.active() ? "Active" : "Closed") + ";");
            String when = w.active() ? "since " + Ui.nz(w.since()) : "finished " + Ui.nz(w.finished());
            VBox txt = new VBox(2, who, Ui.muted(model), Ui.muted(when));
            HBox h = new HBox(10, Icons.tile(stationDid(w.dLoc(), w.dId()), w.active() ? "Active" : "Closed", 40, w.dLoc() + " · " + model), txt);
            h.setAlignment(Pos.CENTER_LEFT);
            taken.getChildren().add(h);
        } else {
            taken.getChildren().add(Ui.muted("Waiting — shown as New on every matching station"));
        }

        VBox history = new VBox(3);
        StackPane historyWrap = Loading.wrap(history);
        historyWrap.setMinHeight(90);
        Loading.set(historyWrap, true, "Loading history…");
        String no = order.getOrderNo();
        live.track(live.service().fetchOrderEvents(no)).whenComplete((evs, ex) -> javafx.application.Platform.runLater(() -> {
            if (!no.equals(selected)) return;
            history.getChildren().clear();
            List<NetEvent> list = ex == null && evs != null ? evs : live.service().getEventHistory().stream()
                    .filter(e -> no.equals(e.orderNo())).toList();
            for (int i = list.size() - 1, n = 0; i >= 0 && n < 8; i--, n++) {
                NetEvent e = list.get(i);
                javafx.scene.shape.Circle dot = new javafx.scene.shape.Circle(4, javafx.scene.paint.Color.web(DossierView.eventColor(e)));
                Label l = new Label(Ui.nz(e.time()) + "   " + e.label() + (e.dLoc() != null ? " · " + e.dLoc() : "")
                        + (e.position() > 0 ? " · pos " + e.position() : ""));
                l.getStyleClass().add("history-line");
                HBox line = new HBox(7, dot, l);
                line.setAlignment(Pos.CENTER_LEFT);
                history.getChildren().add(line);
            }
            if (list.isEmpty()) history.getChildren().add(Ui.muted("No events recorded for this order yet"));
            Loading.set(historyWrap, false, null);
        }));

        Button send = new Button("Send to Equipment");
        send.getStyleClass().add("accent");
        send.setOnAction(e -> SendToEquipmentDialog.show(order, live, notifier));
        Button refresh = new Button("Refresh");
        refresh.setOnAction(e -> live.refreshOrders());
        Button dossier = new Button("Open dossier");
        dossier.setOnAction(e -> OrderDossierDialog.showOrder(order.getOrderNo(), live, notifier));
        HBox actions = new HBox(8, dossier, send, refresh);
        actions.setPadding(new Insets(6, 0, 0, 0));

        VBox c1 = new VBox(10, info);
        VBox c2 = new VBox(8, Ui.section("Work Positions (" + order.getPositions().size() + ")"), posScroll);
        VBox c3 = new VBox(8, Ui.section("Taken by"), taken, Ui.section("History"), historyWrap, actions);
        c1.setPrefWidth(330);
        c2.setPrefWidth(380);
        c3.setPrefWidth(380);
        HBox.setHgrow(c2, Priority.ALWAYS);
        HBox.setHgrow(c3, Priority.ALWAYS);
        HBox cols = new HBox(24, c1, new Separator(javafx.geometry.Orientation.VERTICAL), c2,
                new Separator(javafx.geometry.Orientation.VERTICAL), c3);
        detail.getChildren().addAll(head, new Separator(), cols);
    }

    private static int row(GridPane g, int r, String label, String value) {
        Label l = new Label(label);
        l.getStyleClass().add("muted");
        Label v = new Label(value == null || value.isBlank() ? "-" : value);
        v.setWrapText(true);
        g.add(l, 0, r);
        g.add(v, 1, r);
        return r + 1;
    }

    public Node getView() { return view; }
}
