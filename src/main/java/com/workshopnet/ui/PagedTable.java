package com.workshopnet.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Table with a global search, a filter under every column header, sorting by clicking a header
 * and pagination (5 / 10 / 25 / 50 / 100 rows, 5 by default).
 */
public class PagedTable<T> extends VBox {

    public static final List<Integer> PAGE_SIZES = List.of(5, 10, 25, 50, 100);
    private static final double ROW_H = 44;

    /** Column definition. */
    public static final class Col<T> {
        final String title;
        final Function<T, String> text;
        Function<T, Node> graphic;
        Comparator<T> comparator;
        List<String> choices;
        boolean filter = true;
        boolean sortable = true;
        Pos align = Pos.CENTER_LEFT;
        double width = 120;
        boolean grow;

        private Col(String title, Function<T, String> text) {
            this.title = title;
            this.text = text;
        }

        public static <T> Col<T> of(String title, Function<T, String> text) { return new Col<>(title, text); }

        public Col<T> graphic(Function<T, Node> g) { graphic = g; return this; }
        public Col<T> sortBy(Comparator<T> c) { comparator = c; return this; }
        public Col<T> choices(String... c) { choices = List.of(c); return this; }
        public Col<T> noFilter() { filter = false; return this; }
        public Col<T> noSort() { sortable = false; return this; }
        public Col<T> center() { align = Pos.CENTER; return this; }
        public Col<T> right() { align = Pos.CENTER_RIGHT; return this; }
        public Col<T> width(double w) { width = w; return this; }
        public Col<T> grow() { grow = true; return this; }
    }

    private final List<Col<T>> cols;
    private final TableView<T> table = new TableView<>();
    private final HBox header = new HBox(10);
    private final HBox pager = new HBox(8);
    private final Label range = new Label();
    private final HBox pages = new HBox(4);
    private final Button first = new Button("«"), prev = new Button("‹"), next = new Button("›"), last = new Button("»");
    private final TextField search = new TextField();
    private final Map<Col<T>, String> filters = new HashMap<>();
    private final Map<Col<T>, Button> sortButtons = new HashMap<>();
    private List<T> all = new ArrayList<>();
    private List<T> filtered = new ArrayList<>();
    private Col<T> sortCol;
    private int sortDir = 1;
    private int page;
    private int pageSize = 5;
    private Function<T, String> keyFn;
    private String selectedKey;
    private Consumer<T> onSelect = t -> { };
    private Consumer<T> onOpen;

    @SafeVarargs
    public PagedTable(String title, Col<T>... columns) {
        this.cols = List.of(columns);
        getStyleClass().add("paged-table");

        Label t = new Label(title);
        t.getStyleClass().add("section-title");
        search.setPromptText("Search…");
        search.setPrefWidth(260);
        search.textProperty().addListener((o, a, b) -> { page = 0; apply(); });
        header.getChildren().addAll(t, Ui.spacer(), search);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(10, 12, 10, 12));
        header.getStyleClass().add("paged-header");

        table.setFixedCellSize(ROW_H);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setPlaceholder(Ui.muted("No records match the filters"));
        for (Col<T> c : cols) table.getColumns().add(column(c));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null) {
                if (keyFn != null) selectedKey = keyFn.apply(b);
                onSelect.accept(b);
            }
        });

        table.setRowFactory(tv -> {
            TableRow<T> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (onOpen != null && !row.isEmpty() && e.getButton() == javafx.scene.input.MouseButton.PRIMARY) onOpen.accept(row.getItem());
            });
            return row;
        });

        ComboBox<Integer> size = new ComboBox<>(FXCollections.observableArrayList(PAGE_SIZES));
        size.setValue(pageSize);
        size.setOnAction(e -> { pageSize = size.getValue(); page = 0; apply(); });
        first.setOnAction(e -> { page = 0; apply(); });
        prev.setOnAction(e -> { page = Math.max(0, page - 1); apply(); });
        next.setOnAction(e -> { page++; apply(); });
        last.setOnAction(e -> { page = Integer.MAX_VALUE; apply(); });
        for (Button b : List.of(first, prev, next, last)) b.getStyleClass().add("pg");
        pager.getChildren().addAll(Ui.muted("Rows per page:"), size, range, Ui.spacer(), first, prev, pages, next, last);
        pager.setAlignment(Pos.CENTER_LEFT);
        pages.setAlignment(Pos.CENTER_LEFT);
        pager.setPadding(new Insets(8, 12, 8, 12));
        pager.getStyleClass().add("pager");

        getChildren().addAll(header, table, pager);
        apply();
    }

    private TableColumn<T, T> column(Col<T> c) {
        TableColumn<T, T> col = new TableColumn<>();
        col.setSortable(false);
        col.setReorderable(false);
        col.setPrefWidth(c.width);
        col.setMinWidth(Math.min(c.width, 60));
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        col.setCellFactory(tc -> new TableCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setAlignment(c.align);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else if (c.graphic != null) {
                    setText(null);
                    setGraphic(c.graphic.apply(item));
                } else {
                    setGraphic(null);
                    setText(c.text.apply(item));
                }
            }
        });

        Button sort = new Button(c.title);
        sort.getStyleClass().add("sort-button");
        sort.setMaxWidth(Double.MAX_VALUE);
        sort.setAlignment(c.align == Pos.CENTER_RIGHT ? Pos.CENTER_RIGHT : c.align == Pos.CENTER ? Pos.CENTER : Pos.CENTER_LEFT);
        if (c.sortable) {
            sort.setOnAction(e -> {
                if (sortCol == c) sortDir = -sortDir;
                else { sortCol = c; sortDir = 1; }
                page = 0;
                apply();
            });
        } else {
            sort.setDisable(true);
            sort.setOpacity(1);
        }
        sortButtons.put(c, sort);

        Node filter;
        if (!c.filter) {
            javafx.scene.layout.Region r = new javafx.scene.layout.Region();
            r.setMinHeight(28);
            filter = r;
        } else if (c.choices != null) {
            ComboBox<String> cb = new ComboBox<>();
            cb.getItems().add("All");
            cb.getItems().addAll(c.choices);
            cb.setValue("All");
            cb.setMaxWidth(Double.MAX_VALUE);
            cb.getStyleClass().add("col-filter");
            cb.setOnAction(e -> { filters.put(c, "All".equals(cb.getValue()) ? "" : cb.getValue()); page = 0; apply(); });
            filter = cb;
        } else {
            TextField tf = new TextField();
            tf.setPromptText("Filter");
            tf.getStyleClass().add("col-filter");
            tf.textProperty().addListener((o, a, b) -> { filters.put(c, b); page = 0; apply(); });
            filter = tf;
        }
        VBox box = new VBox(4, sort, filter);
        box.setPadding(new Insets(4, 2, 4, 2));
        box.setFillWidth(true);
        col.setGraphic(box);
        return col;
    }

    /** Extra controls placed in the header bar, left of the search field. */
    public void addHeaderNodes(Node... nodes) {
        header.getChildren().addAll(header.getChildren().size() - 1, List.of(nodes));
    }

    public TextField searchField() { return search; }

    public void setKey(Function<T, String> keyFn) { this.keyFn = keyFn; }

    public void setOnSelect(Consumer<T> c) { onSelect = c; }

    /** Called when the user clicks a row (opens the record's modal). */
    public void setOnOpen(Consumer<T> c) { onOpen = c; }

    public void sortBy(int columnIndex, boolean ascending) {
        sortCol = cols.get(columnIndex);
        sortDir = ascending ? 1 : -1;
        apply();
    }

    public void setItems(List<T> items) {
        all = new ArrayList<>(items);
        apply();
    }

    public List<T> items() { return all; }

    public List<T> filteredItems() { return filtered; }

    public void select(String key) {
        selectedKey = key;
        if (keyFn != null) {
            for (int i = 0; i < filtered.size(); i++) {
                if (key.equals(keyFn.apply(filtered.get(i)))) { page = i / pageSize; break; }
            }
        }
        table.getSelectionModel().clearSelection();
        apply();
    }

    private void apply() {
        String q = search.getText() == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);
        List<T> rows = new ArrayList<>();
        for (T t : all) {
            if (!q.isEmpty()) {
                boolean hit = false;
                for (Col<T> c : cols) {
                    String v = c.text.apply(t);
                    if (v != null && v.toLowerCase(Locale.ROOT).contains(q)) { hit = true; break; }
                }
                if (!hit) continue;
            }
            boolean ok = true;
            for (Map.Entry<Col<T>, String> f : filters.entrySet()) {
                String fv = f.getValue();
                if (fv == null || fv.isBlank()) continue;
                String v = f.getKey().text.apply(t);
                if (f.getKey().choices != null ? !fv.equalsIgnoreCase(v)
                        : v == null || !v.toLowerCase(Locale.ROOT).contains(fv.toLowerCase(Locale.ROOT))) { ok = false; break; }
            }
            if (ok) rows.add(t);
        }
        if (sortCol != null) {
            Col<T> sc = sortCol;
            Comparator<T> cmp = sc.comparator != null ? sc.comparator
                    : Comparator.comparing(t -> Ui.nz(sc.text.apply(t)), String.CASE_INSENSITIVE_ORDER);
            rows.sort(sortDir > 0 ? cmp : cmp.reversed());
        }
        filtered = rows;
        int total = rows.size();
        int pageCount = Math.max(1, (int) Math.ceil(total / (double) pageSize));
        page = Math.max(0, Math.min(page, pageCount - 1));
        int from = page * pageSize;
        int to = Math.min(total, from + pageSize);
        List<T> view = rows.subList(from, to);
        table.getItems().setAll(view);
        table.setPrefHeight(ROW_H * Math.max(view.size(), 1) + 78);
        table.setMinHeight(table.getPrefHeight());
        table.setMaxHeight(table.getPrefHeight());
        range.setText(total == 0 ? "0 of 0" : (from + 1) + "–" + to + " of " + total);

        pages.getChildren().clear();
        int start = Math.max(0, Math.min(page - 3, pageCount - 7));
        for (int i = start; i < Math.min(pageCount, start + 7); i++) {
            int p = i;
            Button b = new Button(String.valueOf(i + 1));
            b.getStyleClass().add("pg");
            if (i == page) b.getStyleClass().add("pg-on");
            b.setOnAction(e -> { page = p; apply(); });
            pages.getChildren().add(b);
        }
        first.setDisable(page == 0);
        prev.setDisable(page == 0);
        next.setDisable(page >= pageCount - 1);
        last.setDisable(page >= pageCount - 1);
        for (Map.Entry<Col<T>, Button> e : sortButtons.entrySet()) {
            Col<T> c = e.getKey();
            e.getValue().setText(c.title + (c.sortable ? (sortCol == c ? (sortDir > 0 ? "  ▲" : "  ▼") : "  ⇅") : ""));
        }
        if (keyFn != null && selectedKey != null) {
            for (T t : view) {
                if (selectedKey.equals(keyFn.apply(t))) { table.getSelectionModel().select(t); break; }
            }
        }
    }

    public TableView<T> table() { return table; }

}
