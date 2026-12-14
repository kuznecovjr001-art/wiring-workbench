package ru.electromontazh.lite;

import android.content.ContentValues;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** "Оборудование" tab: equipment by cabinet zone, link map, terminal strip and step-by-step wiring. */
final class EquipmentScreen {
    private EquipmentScreen() {}

    static String search = "";

    static void renderList(MainActivity a) {
        Equipment.Model m = Layout.grouped(a.db, a.cabinet);
        a.title(a.content, "Wiring");
        // search first (UI2-03): while a query is typed the queues step aside so the results are in sight
        LinearLayout list = a.col(), work = a.col();
        EditText field = WiresScreen.searchField(a, "Search a device, contact or terminal strip .", search, v -> search = v,
                () -> { work.setVisibility(search.isEmpty() ? android.view.View.VISIBLE : android.view.View.GONE); fill(a, list, m, search); });
        a.content.addView(field, a.lp()); a.space(a.content, 6);
        a.item(work, InternalConnectionsScreen.TITLE, "Wire lengths and groups", () -> a.push(InternalConnectionsScreen.PAGE));
        queues(a, work);
        reserves(a, work);
        // reference views in one group; the link map is the «Размещение» tab, so it is not repeated here
        if (MoreScreen.engineering(a)) {
            a.caption(work, "Drawings and lists");
            a.item(work, "Connection diagram", "schematic sheets, search for instrument", () -> SchemeScreen.open(a, ""));
            a.item(work, "Drawings of harnesses", "they're going to be burning behind the harness.", () -> HarnessScreen.open(a, ""));
            a.item(work, "All wires", "complete list of connections", () -> a.push("wires"));
            a.space(work, 8);
        }
        work.setVisibility(search.isEmpty() ? android.view.View.VISIBLE : android.view.View.GONE);
        a.content.addView(work, a.lp());
        DocsScreen.pickBar(a, a.content);
        LinearLayout categories = a.col();
        Runnable draw = new Runnable() {
            @Override public void run() {
                categories.removeAllViews();
                java.util.function.Consumer<String> select = key -> {
                    a.endpointGroup = Integer.parseInt(key);
                    if (!search.isEmpty()) field.setText("");
                    run();
                    fill(a, list, m, search);
                };
                String active = Integer.toString(a.endpointGroup);
                String[][] options = ConnectionOrder.groups();
                android.content.res.Configuration config = a.getResources().getConfiguration();
                if (config.screenWidthDp / config.fontScale < 560) {
                    categories.addView(a.chips(java.util.Arrays.copyOfRange(options, 0, 2), active, select), a.lp());
                    categories.addView(a.chips(java.util.Arrays.copyOfRange(options, 2, 4), active, select), a.lp());
                } else categories.addView(a.chips(options, active, select), a.lp());
            }
        };
        draw.run();
        a.content.addView(categories, a.lp());
        a.content.addView(list, a.lp());
        fill(a, list, m, search);
        if (a.focusSearch) {
            a.focusSearch = false;
            field.post(() -> { field.requestFocus(); ((android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)).showSoftInput(field, 0); });
        }
    }

    /**
     * One main action — wire by wire through the first queue with open ends — then one row per queue: the stages of the
     * route that name a queue (route.json queue). A row goes straight to its wires; the stage's objects are in «Сборка».
     */
    private static void queues(MainActivity a, LinearLayout parent) {
        CabinetProfile route = CabinetWork.route(a.db, a.cabinet);
        java.util.Map<Integer, CabinetWork.Progress> progress = new java.util.LinkedHashMap<>();
        int next = -1;
        if (route != null) for (int n = 1; n <= route.stages.size(); n++) {
            if (route.stages.get(n - 1).queue.isEmpty()) continue;
            CabinetWork.Progress p = CabinetWork.progress(a.db, a.cabinet, n);
            if (p.ends+p.special==0) continue;
            progress.put(n, p);
            if (next<0 && (p.endsDone<p.ends || p.specialDone<p.special)) next=n;
        }
        final int go = next;
        if (go > 0) a.btn(parent, "Wire-by-wire connection · " + route.stages.get(go - 1).queue, () -> WireByWireScreen.open(a, "pstage:" + go), true);
        else a.btn(parent, "Connecting wires to the wire · entire cabinet", () -> WireByWireScreen.open(a, ""), true);
        if (progress.isEmpty()) { a.space(parent, 8); return; }
        a.caption(parent, "Arrangement");
        for (java.util.Map.Entry<Integer, CabinetWork.Progress> e : progress.entrySet()) {
            int n = e.getKey(); CabinetWork.Progress p = e.getValue();
            boolean ready=p.endsDone==p.ends && p.specialDone==p.special;
            String detail=p.ends==0?"":"connected "+p.endsDone+" of "+p.ends+" of course";
            if (p.special>0) detail+=(detail.isEmpty()?"":"\n")+"marker sleeves and presentation "+p.specialDone+" of "+p.special;
            a.item(parent,route.stages.get(n-1).queue,(ready?"✓ ":"")+detail,
                    ()->WireByWireScreen.open(a,"pstage:"+n));
        }
        a.space(parent, 8);
    }

    /**
     * Reserve cores with no contact and no cable belong to no connector card (audit 25.10.2026): their cambric is ticked
     * here, grouped by the harness the table names — nothing is placed where the table does not say.
     */
    private static void reserves(MainActivity a, LinearLayout parent) {
        java.util.Map<String, java.util.List<ContentValues>> byHarness = new java.util.TreeMap<>(Wiring::natCompare);
        for (ContentValues w : a.db.wires(a.cabinet)) {
            if (!Wiring.RESERVE.equals(Db.s(w, "kind")) || Wiring.isRealPoint(Db.s(w, "from_point")) || Wiring.isRealPoint(Db.s(w, "to_point"))) continue;
            if (!Wiring.cableOf(Db.s(w, "cable"), Db.s(w, "core")).isEmpty()) continue;
            String h = Db.s(w, "harness").trim();
            byHarness.computeIfAbsent((h.isEmpty() ? "No harness specified in the table" : "Harness " + h) + " · reserve cable specified", k -> new java.util.ArrayList<>()).add(w);
        }
        if (byHarness.isEmpty()) return;
        a.caption(parent, "Reserve wires");
        for (java.util.Map.Entry<String, java.util.List<ContentValues>> e : byHarness.entrySet()) {
            a.label(parent, e.getKey() + " · " + e.getValue().size());
            for (ContentValues w : e.getValue()) WiresScreen.wireCard(a, parent, w, null);
        }
        a.space(parent, 8);
    }

    /** Connectors as the package names them (card connector) and units of connectors (LA.A01); devices with their own X stay equipment. */
    static boolean connector(CabinetProfile route, String code) { return route != null && route.connector(code); }

    /** A unit whose connectors are listed under it (LA.A01 and its X2–X11): one row of its own before its first connector. */
    private static boolean unit(CabinetProfile route, String code) { return route != null && !route.connectors(code).isEmpty(); }

    private static String parent(CabinetProfile route, String code) { TypePackage.Mark m = route == null ? null : route.mark(code); return m == null ? "" : m.parent; }

    /**
     * Two sections — «Разъёмы» and «Оборудование» — grouped by the places of the map, natural order inside. Only
     * objects with wire ends in the table (owner 24.10.2026): positions without wires are in «Сборка». Also the
     * "Оборудование" mode of the wire list.
     */
    static void fill(MainActivity a, LinearLayout list, Equipment.Model m, String query) {
        list.removeAllViews();
        String q = Wiring.upper(query);
        CabinetProfile route = m.route;
        // zones fold (audit 21.10: 50 device cards were built on every visit); the first group with work left opens by itself
        List<Object[]> groups = new ArrayList<>();
        String open = null;
        // the cabinet body and the M6 studs are protective earth points (decision of 25.10.2026): a subgroup of their own
        Equipment.Zone pe = new Equipment.Zone("PE", "PE points");
        for (Equipment.Zone z : m.zones.values()) for (String d : z.devices) if (pePoint(d) && !pe.devices.contains(d)) pe.devices.add(d);
        List<Equipment.Zone> zones = new ArrayList<>(m.zones.values());
        if (!pe.devices.isEmpty()) zones.add(pe);
        for (int category : ConnectionOrder.GROUP_ORDER) {
            if ("equipment".equals(a.page) && q.isEmpty() && !a.picking && category != a.endpointGroup) continue;
            for (Equipment.Zone z : zones) {
                List<String> hits = new ArrayList<>();
                for (String d : z.devices) {
                    if (unit(route, d) || pePoint(d) != (z == pe)) continue;
                    int[] e = m.ends.get(d);
                    if (e == null || e[1] == 0) continue;
                    // The parent unit remains equipment and opens its own connector cards.
                    if (category == ConnectionOrder.EQUIPMENT) {
                        String u = parent(route, d);
                        if (!u.isEmpty() && unit(route, u) && !hits.contains(u) && !contains(groups, u) && sum(m, u)[1] > 0
                                && (q.isEmpty() || Wiring.upper(u + " " + route.name(u)).contains(q))) hits.add(u);
                    }
                    if (ConnectionOrder.group(d) == category
                            && (q.isEmpty() || Wiring.upper(d + " " + WiresScreen.equipName(a, d)).contains(q))) hits.add(d);
                }
                if (hits.isEmpty()) continue;
                String key = "zone:" + category + ":" + z.key;
                int[] e = new int[2];
                for (String d : hits) if (!unit(route, d)) { int[] x = m.ends.get(d); e[0] += x[0]; e[1] += x[1]; }
                if (open == null && e[0] < e[1]) open = key;
                groups.add(new Object[]{category, z, hits, key, e});
            }
        }
        int section = -1;
        for (Object[] g : groups) {
            int category = (Integer) g[0];
            Equipment.Zone z = (Equipment.Zone) g[1];
            @SuppressWarnings("unchecked") List<String> hits = (List<String>) g[2];
            String key = (String) g[3]; int[] e = (int[]) g[4];
            if (section != category) {
                int n = 0; for (Object[] o : groups) if ((Integer) o[0] == category) for (Object d : (List<?>) o[2]) if (!unit(route, (String) d)) n++;
                a.caption(list, ConnectionOrder.GROUP_LABELS[category] + " · " + n);
                section = category;
            }
            boolean expanded = !q.isEmpty() || a.picking || a.expanded.contains(key) || (key.equals(open) && !a.expanded.contains("-" + key));
            int count = 0; for (String d : hits) if (!unit(route, d)) count++;
            android.widget.Button head = a.button((expanded ? "▾ " : "▸ ") + z.title + " · " + count + (e[1] > 0 ? " · " + e[0] + "/" + e[1] : ""), () -> {
                if (expanded) { a.expanded.remove(key); a.expanded.add("-" + key); } else { a.expanded.add(key); a.expanded.remove("-" + key); }
                fill(a, list, m, query);
            }, false);
            head.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
            LinearLayout.LayoutParams hp = a.lp(); hp.bottomMargin = a.dp(4); list.addView(head, hp);
            if (expanded) for (String d : hits)
                card(a, list, d, unit(route, d) ? unitTitle(route, d) : WiresScreen.equipName(a, d), unit(route, d) ? sum(m, d) : m.ends.get(d));
        }
        if (groups.isEmpty()) a.label(list, q.isEmpty()
                ? "There are no items of this type in the table."
                : "Nothing found. Try the symbol without a blank, for example.");
    }

    /** «Блок управления · разъёмы X2–X11»: the unit's name and the range of its connectors. */
    private static String unitTitle(CabinetProfile route, String unit) {
        List<String> c = route.connectors(unit);
        String first = c.get(0).substring(unit.length() + 1), last = c.get(c.size() - 1).substring(unit.length() + 1);
        return route.name(unit) + " · breakups " + (c.size() == 1 ? first : first + "–" + last);
    }

    /** «Корпус», «Шпилька М6»: points of protective earth, not equipment. */
    static boolean pePoint(String device) { String u = Wiring.upper(device); return u.startsWith("КОРПУС") || u.startsWith("ШПИЛЬКА"); }

    private static boolean contains(List<Object[]> groups, String code) {
        for (Object[] g : groups) if (((List<?>) g[2]).contains(code)) return true;
        return false;
    }

    private static int[] sum(Equipment.Model m, String prefix) {
        int[] out = new int[2];
        for (Map.Entry<String, int[]> e : m.ends.entrySet()) if (e.getKey().equals(prefix) || e.getKey().startsWith(prefix + ".")) { out[0] += e.getValue()[0]; out[1] += e.getValue()[1]; }
        return out;
    }

    /** One compact line of the list (56 dp): designation · name · ends marked, a chevron that opens the card. */
    private static void card(MainActivity a, LinearLayout list, String code, String name, int[] ends) {
        LinearLayout c = a.row();
        c.setPadding(a.dp(12), a.dp(6), a.dp(8), a.dp(6)); c.setMinimumHeight(a.dp(56));
        c.setBackground(a.press(a.outlined(MainActivity.CARD, Theme.LINE, 10), 10));
        boolean done = ends[0] == ends[1];
        LinearLayout info = a.col();
        info.addView(a.mono(code, 16, MainActivity.INK));
        // the name wraps instead of «…»: at a large font the position number was cut off (owner task 26.10.2026, п. 7)
        if (!name.isEmpty()) info.addView(a.text(name, 13, MainActivity.SUB, false));
        c.addView(info, a.weight());
        c.addView(a.mono(done ? "✓ " + ends[1] : ends[0] + " / " + ends[1], 14, done ? MainActivity.OK : MainActivity.SUB));
        android.widget.ImageView chevron = new android.widget.ImageView(a); chevron.setImageResource(R.drawable.ic_chevron); chevron.setColorFilter(Theme.HINT);
        c.addView(chevron, new LinearLayout.LayoutParams(a.dp(24), a.dp(24)));
        LinearLayout.LayoutParams p = a.lp(); p.bottomMargin = a.dp(4); list.addView(c, p);
        c.setOnClickListener(v -> MontageScreen.openFromList(a, code));
        if (a.picking && "equipment".equals(a.page)) { DocsScreen.pickBox(a, c, code); c.setOnClickListener(v -> DocsScreen.toggle(a, code)); }
        c.setContentDescription(code + " " + name + ", after all, noted " + ends[0] + " of " + ends[1]);
    }

    // ------------------------------------------------------------------ map

    // ------------------------------------------------------------------ terminal strip

    /** Rows of one object's pinout: grouped by own position, natural order, jumpers as two rows. */
    static List<SchemeViews.StripRow> stripRows(List<ContentValues> wires, Map<Long, Integer> att) {
        List<SchemeViews.StripRow> rows = new ArrayList<>();
        for (ContentValues w : wires) {
            int ends = att.get(Db.id(w));
            Wiring.State st = Db.state(w);
            String kind = Db.s(w, "kind");
            boolean pe = Db.pe(w);
            for (int bit : new int[]{1, 2}) {
                if ((ends & bit) == 0) continue;
                boolean a = bit == 1;
                if (a ? !st.needA : !st.needB) continue;
                SchemeViews.StripRow r = new SchemeViews.StripRow();
                r.wire = w; r.field = a ? "done_a" : "done_b"; r.pe = pe; r.special = Wiring.needsSleeve(kind) || Wiring.SCREEN.equals(kind);
                String here = Db.endText(w, a);
                r.pin = here.contains(" : ") ? here.substring(here.indexOf(" : ") + 3) : "·";
                r.core = WiresScreen.designation(w);
                r.otherReal = Wiring.isRealPoint(Db.s(w, a ? "to_point" : "from_point"));
                r.other = r.otherReal ? WiresScreen.endText(w, !a) : (Db.s(w, a ? "to_point" : "from_point").trim().isEmpty() ? "no response" : Db.s(w, a ? "to_point" : "from_point").trim());
                r.doneHere = a ? st.doneA : st.doneB; r.doneOther = a ? st.doneB : st.doneA;
                r.pinPosition = here.contains(" : ") ? here.substring(0, here.indexOf(" : ")) : here;
                rows.add(r);
            }
            // Reserve cambric / open-end dressing is its own operation at this place.
            if (st.needSleeve) {
                String here = WiresScreen.hereEnd(w, ends);
                SchemeViews.StripRow r = new SchemeViews.StripRow();
                r.wire = w; r.field = "sleeve_done"; r.special = true; r.core = WiresScreen.designation(w);
                r.pin = here.contains(" : ") ? here.substring(here.indexOf(" : ") + 3) : "—";
                r.other = Wiring.sleeveLabel(kind, false, st.needSleeve2); r.doneHere = st.sleeve;
                r.pinPosition = here.contains(" : ") ? here.substring(0, here.indexOf(" : ")) : "";
                rows.add(r);
                if (st.needSleeve2) {
                    SchemeViews.StripRow r2 = new SchemeViews.StripRow();
                    r2.wire = w; r2.field = "sleeve_b_done"; r2.special = true; r2.core = r.core; r2.pin = r.pin; r2.pinPosition = r.pinPosition;
                    r2.other = Wiring.sleeveLabel(kind, true, true); r2.doneHere = st.sleeve2;
                    rows.add(r2);
                }
            }
        }
        rows.sort((x, y) -> {
            int p = Wiring.natCompare(x.pinPosition, y.pinPosition);
            if (p != 0) return x.pinPosition.isEmpty() ? 1 : y.pinPosition.isEmpty() ? -1 : p;
            int c = Wiring.natCompare(x.pin, y.pin);
            return c != 0 ? c : Wiring.natCompare(x.core, y.core);
        });
        List<SchemeViews.StripRow> out = new ArrayList<>();
        String group = null;
        Set<String> positions = new HashSet<>();
        for (SchemeViews.StripRow r : rows) positions.add(r.pinPosition);
        for (SchemeViews.StripRow r : rows) {
            if (positions.size() > 1 && !r.pinPosition.equals(group)) out.add(SchemeViews.StripRow.header(r.pinPosition.isEmpty() ? "Reserve / discharge" : r.pinPosition));
            group = r.pinPosition;
            out.add(r);
        }
        return out;
    }

    static void renderStrip(MainActivity a, List<ContentValues> wires, Map<Long, Integer> att) {
        List<SchemeViews.StripRow> rows = stripRows(wires, att);
        if (rows.isEmpty()) { a.label(a.content, "There are no lines for this location on the statement."); return; }
        a.content.addView(a.text("The left-hand output is marked to mark this end. The line is long, sectional, stamp; from there, the second end is moved. The screen, reserve or open end is the end.", 12, MainActivity.SUB, false));
        a.label(a.content, "Figure 2D: Conclusions on the table of compounds, without physical location of the nests. The view on the mounting or docking side is not shown - the map of the nests is not confirmed.");
        a.space(a.content, 6);
        SchemeViews.TerminalStripView[] view = new SchemeViews.TerminalStripView[1];
        view[0] = new SchemeViews.TerminalStripView(a, rows, new SchemeViews.StripListener() {
            @Override public void onPin(SchemeViews.StripRow r) {
                // Removal awaits confirmation. A jumper may also have its other end on this strip.
                WiresScreen.mark(a,r.wire,r.field,!r.doneHere);
                for (SchemeViews.StripRow same:rows) if (same.wire==r.wire) {
                    same.doneHere=Db.b(same.wire,same.field);
                    if ("done_a".equals(same.field)) same.doneOther=Db.b(same.wire,"done_b");
                    if ("done_b".equals(same.field)) same.doneOther=Db.b(same.wire,"done_a");
                }
                view[0].invalidate();
            }
            @Override public void onRow(SchemeViews.StripRow r) {
                boolean a1 = "done_a".equals(r.field);
                String other = r.otherReal ? Wiring.normPos(Db.s(r.wire, a1 ? "to_point" : "from_point")) : "";
                WiresScreen.wireDetails(a, r.wire, other);
            }
        });
        a.content.addView(view[0], a.lp());
    }
}
