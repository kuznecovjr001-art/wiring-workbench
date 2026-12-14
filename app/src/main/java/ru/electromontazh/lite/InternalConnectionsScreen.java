package ru.electromontazh.lite;

import static ru.electromontazh.lite.Db.s;

import android.content.ContentValues;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ru.electromontazh.lite.InternalConnections.Group;
import ru.electromontazh.lite.InternalConnections.Order;
import ru.electromontazh.lite.InternalConnections.Row;

final class InternalConnectionsScreen {
    static final String PAGE = "internalConnections";
    static final String TITLE = "Internal connections";
    private static final int PAGE_SIZE = 30;

    static final class State {
        String scope = "";
        String query = "";
        Group group = Group.ALL;
        Order order = Order.TABLE;
        int limit = PAGE_SIZE;

        void restore(Bundle saved) {
            if (saved == null) return;
            scope = saved.getString("scope", "");
            query = saved.getString("query", "");
            group = Group.valueOf(saved.getString("group", Group.ALL.name()));
            order = Order.valueOf(saved.getString("order", Order.TABLE.name()));
            limit = saved.getInt("limit", PAGE_SIZE);
        }

        Bundle save() {
            Bundle saved = new Bundle();
            saved.putString("scope", scope);
            saved.putString("query", query);
            saved.putString("group", group.name());
            saved.putString("order", order.name());
            saved.putInt("limit", limit);
            return saved;
        }
    }

    private InternalConnectionsScreen() {}

    static void render(MainActivity a) {
        a.title(a.content, TITLE);
        a.allRowsCheck = false;
        State state = a.internalConnections;
        ContentValues cabinet = a.db.one("cabinets", a.cabinet);
        String scope = s(cabinet, "instance_uuid") + ":" + s(cabinet, "type_code")
                + ":" + s(cabinet, "variant_code") + ":" + s(cabinet, "revision_code");
        if (!state.scope.equals(scope)) {
            state.scope = scope;
            state.group = Group.ALL;
            state.query = "";
            state.limit = PAGE_SIZE;
        }
        List<ContentValues> wires = a.db.wires(a.cabinet);
        String place = catalogPlace(a, cabinet);
        boolean needsPlacePicker = false;
        if (place.isEmpty()) {
            Set<String> places = InternalConnections.places(wires);
            if (places.size() == 1) place = places.iterator().next();
            else if (!places.isEmpty()) {
                needsPlacePicker = true;
                place = choosePlace(a, places, "internalPlace:" + scope);
                if (place.isEmpty()) {
                    a.label(a.content, "The table lists multiple locations. Select the cabinet location.");
                    return;
                }
            }
        }
        if (!needsPlacePicker && !place.isEmpty()) a.label(a.content, "Cabinet location · " + place);
        Map<String, String> corrected = a.db.onSiteByWire(a.cabinet);
        List<Row> rows = InternalConnections.rows(wires, place,
                wire -> Arrays.asList(corrected.getOrDefault(Db.wireKey(wire), "").split(", ")).contains("length"),
                wire -> a.db.previousLength(cabinet, wire));
        long review = rows.stream().filter(row -> row.group == Group.REVIEW).count();
        LinearLayout results = a.col();
        a.item(a.content, "Group · " + state.group.label, "", () -> chooseGroup(a, review));
        a.item(a.content, "Sort · " + state.order.label, "", () -> chooseOrder(a));
        a.space(a.content, 8);
        a.content.addView(WiresScreen.searchField(a, "Find a wire or contact", state.query, query -> {
            state.query = query;
            state.limit = PAGE_SIZE;
        }, () -> fill(a, results, rows, review)), a.lp());
        a.content.addView(results, a.lp());
        fill(a, results, rows, review);
    }

    private static String catalogPlace(MainActivity a, ContentValues cabinet) {
        Catalog.Type type = Catalog.type(a, s(cabinet, "type_code"));
        Catalog.Revision revision = type == null ? null : type.revision(s(cabinet, "revision_code"), s(cabinet, "variant_code"));
        return revision == null ? "" : revision.cabinetPlace;
    }

    private static String choosePlace(MainActivity a, Set<String> places, String key) {
        String saved = Theme.prefs(a).getString(key, "");
        String selected = places.contains(saved) ? saved : "";
        a.item(a.content, selected.isEmpty() ? "Choose a cabinet location" : "Location · " + selected, "", () -> {
            List<String> options = new ArrayList<>(places);
            List<Runnable> actions = new ArrayList<>();
            for (String place : options) actions.add(() -> {
                Theme.prefs(a).edit().putString(key, place).apply();
                a.internalConnections.group = Group.ALL;
                refresh(a);
            });
            a.choose("Cabinet location", options, actions);
        });
        return selected;
    }

    private static void chooseGroup(MainActivity a, long review) {
        List<String> names = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (Group group : Group.values()) {
            if (group == Group.REVIEW && review == 0) continue;
            names.add(group.label + (group == Group.REVIEW ? " · " + review : ""));
            actions.add(() -> {
                a.internalConnections.group = group;
                refresh(a);
            });
        }
        a.choose("Connection group", names, actions);
    }

    private static void chooseOrder(MainActivity a) {
        List<String> names = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (Order order : Order.values()) {
            names.add(order.label);
            actions.add(() -> {
                a.internalConnections.order = order;
                refresh(a);
            });
        }
        a.choose("Sort within each group", names, actions);
    }

    private static void refresh(MainActivity a) {
        a.internalConnections.limit = PAGE_SIZE;
        a.scroller.scrollTo(0, 0);
        a.render();
    }

    private static void fill(MainActivity a, LinearLayout box, List<Row> rows, long review) {
        box.removeAllViews();
        State state = a.internalConnections;
        if (review > 0 && state.group != Group.REVIEW)
            a.label(box, Group.REVIEW.label + " · " + review);
        List<Row> shown = new ArrayList<>();
        for (Row row : rows) {
            boolean inGroup = row.group == state.group || (state.group == Group.ALL && row.group != Group.REVIEW);
            if (inGroup && WiresScreen.searchMatches(row.wire, state.query)) shown.add(row);
        }
        shown.sort(InternalConnections.comparator(state.order));
        if (shown.isEmpty()) {
            a.label(box, state.query.isEmpty() ? "No connections in this group." : "No matches found.");
            return;
        }
        int count = Math.min(shown.size(), state.limit);
        Group group = null;
        for (int i = 0; i < count; i++) {
            Row row = shown.get(i);
            if (state.group == Group.ALL && row.group != group) {
                group = row.group;
                a.caption(box, group.label);
            }
            item(a, box, row);
        }
        a.label(box, "Showing " + count + " of " + shown.size());
        if (count < shown.size()) a.btn(box, "Show more", () -> {
            state.limit += PAGE_SIZE;
            fill(a, box, rows, review);
        }, false);
    }

    private static void item(MainActivity a, LinearLayout box, Row row) {
        ContentValues wire = row.wire;
        String addresses = Db.endText(wire, true) + " → " + Db.endText(wire, false);
        if (row.group == Group.REVIEW) {
            String placeA = s(wire, "from_place"), placeB = s(wire, "to_place");
            String locations = (placeA.isEmpty() ? "—" : placeA) + " → " + (placeB.isEmpty() ? "—" : placeB);
            a.item(box, Db.designation(wire), addresses + "\nTable locations · " + locations + "\n" + row.length, () ->
                    a.alert("Table row", s(wire, "source_ref").isEmpty() ? "Check location and contact against the source table." : s(wire, "source_ref")));
            return;
        }
        LinearLayout details = a.col();
        details.setVisibility(View.GONE);
        a.item(box, Db.designation(wire), addresses + "\n" + row.length, () -> {
            boolean show = details.getVisibility() != View.VISIBLE;
            if (show && details.getChildCount() == 0) {
                if (a.wireFlags == null) a.wireFlags = a.db.wireFlags(a, a.cabinet);
                WiresScreen.wireCard(a, details, wire, null);
            }
            details.setVisibility(show ? View.VISIBLE : View.GONE);
        });
        box.addView(details, a.lp());
    }
}
