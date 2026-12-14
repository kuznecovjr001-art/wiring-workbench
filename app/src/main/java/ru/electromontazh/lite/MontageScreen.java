package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.text.TextUtils;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static ru.electromontazh.lite.MainActivity.*;

/** "Монтаж" tab: route, stages, nodes, remaining work, journal, undo, parts and node check. */
final class MontageScreen {
    private MontageScreen() {}

    /** «Состав изделия» search; its own text, so it never filters the wire list of «Расключение». */
    static String search = "";

    // ================================================================ assembly / nodes

    static void renderNodes(MainActivity a) {
        MainActivity.Snapshot snap = a.new Snapshot();
        if (a.node < 0) { renderRoute(a, snap); return; }
        ContentValues curr = snap.byId.get(a.node);
        if (curr == null) { a.node = -1; renderRoute(a, snap); return; }
        String objectCode = s(curr, "name");
        a.title(a.content, CabinetWork.panelLabel(objectCode) + (WiresScreen.deviceName(a, objectCode).isEmpty() ? "" : " · " + WiresScreen.deviceName(a, objectCode)));
        if(objectCode.startsWith("The board is assembled №"))a.label(a.content,CabinetWork.panelFullTitle(a.db,a.cabinet,objectCode));
        if (!WiresScreen.deviceModel(a, objectCode).isEmpty()) a.label(a.content, WiresScreen.deviceModel(a, objectCode));
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        TypePackage.Mark own = prof == null ? null : prof.mark(objectCode);
        if (own != null && "device".equals(own.card) && !own.note.isEmpty()) a.label(a.content, own.note); // a revision's remark on the device
        WiresScreen.renderObjectSerial(a, objectCode);
        renderInstallation(a, objectCode);
        String path = a.db.path(a.node);
        if (path.contains(" › ")) a.label(a.content, path.substring(0, path.lastIndexOf(" › ")));
        List<ContentValues> kids = new ArrayList<>(snap.kids(a.node));
        kids.removeIf(k->s(k,"name").startsWith("LA.A01.X") && a.db.partsForObject(a.cabinet,s(k,"name")).isEmpty() && Db.attached(snap.wires,Collections.singletonList(s(k,"name"))).isEmpty());
        kids.sort((x,y)->Wiring.natCompare(s(x,"name"),s(y,"name")));
        boolean equipment = !WiresScreen.deviceName(a, objectCode).isEmpty() || own != null && "device".equals(own.card);
        if (!kids.isEmpty() && !equipment && !objectCode.startsWith("The board is assembled")) {
            a.caption(a.content, "Hidden and equipment");
            for (ContentValues k : kids) nodeRow(a, snap, k, -1);
            return;
        }
        List<ContentValues> parts = a.db.partsForObject(a.cabinet, objectCode);
        for (ContentValues item : parts) {
            if (item.getAsLong("assembly_id") != a.node && !snap.subtree(a.node).contains(item.getAsLong("assembly_id"))) {
                ContentValues panel = snap.byId.get(item.getAsLong("assembly_id"));
                a.label(a.content, "Accounted: " + (panel == null ? "assembly panel" : s(panel, "name")) + ". One initial position of the convoy.");
            }
        }
        List<String> pre = snap.prefixes(a.node);
        if(objectCode.startsWith("The board is assembled"))for(ContentValues part:parts) {String code=CabinetWork.partCode(a.db,a.cabinet,part);if(!code.startsWith("BOM|"))pre.add(code);}
        if(CabinetWork.UPPER.equals(objectCode)||CabinetWork.LOWER.equals(objectCode))a.label(a.content,"Below is the composition of the break-up of this place.");
        Map<Long, Integer> att = Db.attached(snap.wires, pre);
        List<ContentValues> wires = new ArrayList<>();
        for (ContentValues w : snap.wires) if (att.containsKey(Db.id(w))) wires.add(w);
        a.space(a.content, 4);
        if ("parts".equals(a.section) && a.sectionAuto && parts.isEmpty() && !wires.isEmpty()) a.section = "wires";
        // A block with its own connectors (LA.A01, devices with X) opens on connector cards, not on hundreds of rows.
        boolean connectorsHere = !kids.isEmpty() && equipment;
        // The 3D shortcut requests the pending operations for the entire block.
        boolean notes="notes".equals(a.nodeWireFilter);
        boolean pending=connectorsHere && ("left".equals(a.nodeWireFilter) || notes
                || ("wires".equals(a.section) && !a.sectionAuto));
        if (connectorsHere && "wires".equals(a.section) && !pending) a.section = "connectors";
        if (!connectorsHere && "connectors".equals(a.section)) a.section = "wires";
        String[][] sections = connectorsHere
                ? new String[][]{{"connectors", "Connectors · " + kids.size()}, {"scheme", "Contacts"}, {"parts", "Parts list · " + parts.size()}}
                : new String[][]{{"wires", "Conductors · " + wires.size()}, {"scheme", "Contacts"}, {"parts", "Parts list · " + parts.size()}};
        // every object: composition, wiring, 3D and a one-tap print, like the connector cards
        sections = WiresScreen.cardTabs(a, objectCode, sections[0], sections[1], sections[2], new String[]{UdxScreen.SECTION, "3D"});
        if (pending) {
            String[][] choices=new String[sections.length+1][];
            choices[0]=new String[]{"wires",notes ? "Notes" :
                    "left".equals(a.nodeWireFilter) ? "Stayed here." : "Conductors · "+wires.size()};
            System.arraycopy(sections,0,choices,1,sections.length);
            sections=choices;
        }
        WiresScreen.objectActions(a, objectCode, !wires.isEmpty());
        a.space(a.content, 6);
        a.content.addView(a.chips(sections, a.section, k -> { a.section = k; a.sectionAuto = false; a.wireShow = WiresScreen.CARD_PAGE; a.render(); }));
        a.space(a.content, 8);
        if (WiresScreen.cardTab(a, objectCode)) return;
        if ("UD.X073".equals(objectCode) && MoreScreen.engineering(a)) {
            a.label(a.content, "47 contacts in the composition; 26 active findings in the statement.");
            a.space(a.content, 6);
        }
        if ("connectors".equals(a.section)) {
            for (ContentValues k : kids) {
                String code = s(k, "name");
                int[] state = connectionRemaining(a, code);
                CabinetWork.Progress p = new CabinetWork.Progress(); p.ends = state[1]; p.endsDone = state[1] - state[0];
                String shortCode = code.startsWith(objectCode + ".") ? code.substring(objectCode.length() + 1) : code;
                stageCard(a, shortCode + (WiresScreen.deviceName(a, code).isEmpty() || code.startsWith(objectCode + ".") ? "" : " · " + WiresScreen.deviceName(a, code)), p, () -> openFromList(a, code));
            }
        }
        else if ("scheme".equals(a.section)) EquipmentScreen.renderStrip(a, wires, att);
        else if ("wires".equals(a.section)) WiresScreen.renderNodeWires(a, wires, att, pre);
        else if ("check".equals(a.section)) renderCheck(a, snap, pre);
        else if (UdxScreen.SECTION.equals(a.section)) CabinetScreen.objectTab(a, objectCode, parts, wires, att);
        else renderNodeParts(a, parts);
    }

    /** Opens an object and remembers where the operator came from, so Back returns there. */
    static void openFromList(MainActivity a, String code) {
        a.remember();
        a.highlightWire = -1;
        openHandbookNode(a, code);
    }


    /** Wires attached to an object (with its child connectors) and their local end masks. */
    static Map<Long, Integer> attachedHere(MainActivity a, String code, List<ContentValues> out) {
        long n = a.db.findNode(a.cabinet, code);
        List<String> pre = n >= 0 ? Db.prefixList(a.db.subtree(a.cabinet, n)) : Collections.singletonList(code);
        Map<Long, Integer> att = Db.attached(a.db.wires(a.cabinet), pre);
        for (ContentValues w : a.db.wires(a.cabinet)) if (att.containsKey(Db.id(w))) out.add(w);
        return att;
    }

    /** Physical index of ONE cabinet rather than a flat checklist of generic steps. */
    static void renderRoute(MainActivity a, MainActivity.Snapshot snap) {
        a.title(a.content, "Cabinet parts");
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        // the revision the cabinet works by: an old cabinet without a code takes its package by its wires (TypeStore.packageOf)
        a.label(a.content, "Source: " + (prof != null && prof.pkg != null ? prof.pkg.designation + " · " + new Catalog.Revision(prof.pkg).title
                : Catalog.label(a, a.db.one("cabinets", a.cabinet))));
        a.space(a.content, 4);
        LinearLayout results = a.col();
        EditText field = WiresScreen.searchField(a, "Find a breakup, equipment, contact or wire", search, v -> search = v, () -> fillCabinetSearch(a, results, snap));
        field.setContentDescription("Search the cabinet directory");
        a.content.addView(field, a.lp());
        a.content.addView(results, a.lp());
        fillCabinetSearch(a, results, snap);
        Db.Summary totals = a.db.summary(a.cabinet);
        if (totals.parts + totals.wires == 0) {
            LinearLayout welcome = a.card(a.content);
            a.label(welcome, "The directory is not yet connected to this copy.");
            a.btn(welcome, "Import parts CSV", () -> MoreScreen.openFile(a, REQ_PARTS), true); a.btn(welcome, "Import wiring CSV", () -> MoreScreen.openFile(a, REQ_WIRES), false);
        }
        dashboard(a, CabinetWork.cabinetProgress(a.db, a.cabinet), totals);
        if (prof != null) {
            a.caption(a.content, "Assembly stages");
            for (int i = 1; i <= prof.stages.size(); i++) { final int selected = i; stageCard(a, DeskScreen.stageTitle(a, i), CabinetWork.progress(a.db, a.cabinet, i), () -> openStage(a, selected)); }
        } else {
            a.caption(a.content, "Cabinet units");
            for (ContentValues n : snap.kids(-1)) stageCard(a, s(n, "name"), CabinetWork.nodeProgress(a.db, a.cabinet, n), () -> openFromList(a, s(n, "name")));
        }
        // whole-cabinet views after the stages, in one group
        a.caption(a.content, "The entire cabinet");
        a.item(a.content, R.drawable.ic_tab_nodes, "Cabinet parts", "wood of subassemblies and equipment", () -> TreeScreen.open(a));
        a.item(a.content, R.drawable.ic_list, "Remaining work", "what's left over the entire cabinet", () -> renderRemaining(a));
        if (totals.toVerify > 0) a.label(a.content, "Check against the source: " + totals.toVerify + " lineline: Statement may not be complete.");
    }

    /** Truthful cabinet progress: % of counted montage operations, never QC or acceptance. */
    static void dashboard(MainActivity a, CabinetWork.Progress p, Db.Summary totals) {
        LinearLayout c = a.card(a.content);
        LinearLayout head = a.row();
        TextView pct = a.text(p.percentText(), 34, p.complete() ? OK : INK, true);
        pct.setContentDescription("Installation completed on " + (p.percent() < 0 ? "unknown" : p.percent() + " %"));
        head.addView(pct);
        LinearLayout side = a.col(); side.setPadding(a.dp(14), 0, 0, 0);
        side.addView(a.text("Installation completed", 15, INK, true));
        side.addView(a.text(p.total() == 0 ? "No work defined" : p.done() + " of " + p.total() + " number of transactions left " + p.remaining(), 13, SUB, false));
        head.addView(side, a.weight());
        c.addView(head); a.space(c, 8);
        c.addView(a.bar(p.done(), p.total(), p.complete() ? OK : ACCENT), a.lp()); a.space(c, 10);
        if (p.milestones > 0) a.stat(c, "Collection units collected", p.milestonesDone, p.milestones, "");
        if (p.installations > p.milestones) a.stat(c, "Cells and equipment installed", p.installed - p.milestonesDone, p.installations - p.milestones, "");
        if (p.ends > 0) a.stat(c, "Wiring ends connected", p.endsDone, p.ends, "");
        if (p.special > 0) a.stat(c, "Marking of backup wires", p.specialDone, p.special, "");
        long reports = a.db.remarks(a.cabinet, false);
        LinearLayout warnings = a.row();
        if (totals.toVerify > 0) warnings.addView(a.badge("Check against the source", WARN, WARN_BG));
        if (reports > 0) a.addBadge(warnings, a.badge("Observations: " + reports, WARN, WARN_BG));
        if (warnings.getChildCount() > 0) { c.addView(warnings); a.space(c, 6); }
        c.addView(a.text("1 0 is all recorded installation operations. This is not an electrical check or a non-admission check by the TCI.", 12, SUB, false));
    }

    static void stageCard(MainActivity a, String name, CabinetWork.Progress p, Runnable open) {
        LinearLayout c = a.card(a.content);
        LinearLayout head = a.row();
        head.addView(a.text(name + "  ›", 17, INK, true), a.weight());
        head.addView(a.text(p.percentText(), 16, p.complete() ? OK : INK, true));
        c.addView(head); a.space(c, 6);
        c.addView(a.bar(p.done(), p.total(), p.complete() ? OK : ACCENT), a.lp()); a.space(c, 6);
        a.label(c, (p.total() > 0 ? p.done() + "/" + p.total() + " · " : "") + p.label());
        c.setMinimumHeight(a.dp(56)); c.setOnClickListener(v -> open.run());
        c.setContentDescription(name + ", " + p.percentText() + ", " + p.label());
    }

    static int[] connectionRemaining(MainActivity a, String code) {
        // the same ends as the unit's card (Db.attached: a reserve counts where its cable is wired) — audit 07.11.2026, В4
        int left=0,total=0;List<ContentValues> wires=a.db.wires(a.cabinet);Map<Long,Integer> att=Db.attached(wires,Collections.singletonList(code));
        for(ContentValues wire:wires){Integer m=att.get(Db.id(wire));if(m==null)continue;left+=Db.remainingAt(wire,m);total+=Db.requiredAt(wire,m);}
        return new int[]{left,total};
    }

    /** Opens a stage so that Back returns to where the fitter was (main screen, another stage), not to «Состав изделия». */
    static void openStage(MainActivity a, int number) {
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        a.remember(); a.stage = Math.max(1, Math.min(prof == null ? 1 : prof.stages.size(), number)); a.node = -1; a.page = "stage"; a.highlightWire = -1; a.render();
    }

    /**
     * One stage of the cabinet's route, the same screen for every type (the KD stages, owner 24.10.2026): where it
     * is drawn, its cards and «Установлено» marks, fasteners and materials for reference, the technical requirements of
     * the drawing. Everything comes from the package (docs/CABINET_PACKAGE_RU.md); nothing here knows a type.
     */
    static void renderStage(MainActivity a) {
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        // no route: back to the main screen, rendered after this pass
        if (prof == null) { a.page = "desk"; a.handler.post(a::render); return; }
        int st = a.stage < 1 || a.stage > prof.stages.size() ? 1 : a.stage;
        CabinetProfile.Stage s = prof.stages.get(st - 1);
        CabinetWork.Progress progress = CabinetWork.progress(a.db, a.cabinet, st);
        LinearLayout head = a.row(); head.addView(a.text(DeskScreen.stageTitle(a, st), 21, INK, true), a.weight()); head.addView(a.text(progress.percentText(), 24, progress.complete() ? OK : INK, true)); a.content.addView(head);
        if (!s.view.isEmpty()) a.label(a.content, s.view);
        a.space(a.content, 6); a.content.addView(a.bar(progress.done(), progress.total(), progress.complete() ? OK : ACCENT), a.lp()); a.space(a.content, 6);
        a.label(a.content, (progress.total() > 0 ? progress.done() + "/" + progress.total() + " · " : "") + progress.label());
        // wiring onto what is not marked as installed yet: said, never blocked (audit 07.11.2026, В6)
        int left = 0;
        for (int w : s.warnUnmarked) { CabinetWork.Progress p = CabinetWork.progress(a.db, a.cabinet, w); left += p.installations - p.installed; }
        if (left > 0) {
            TextView w = a.text("Not initially noted \"Approved» " + stages(s.warnUnmarked) + ": " + left + ". You can mark, you can check that the product is still in place.", 15, WARN, false);
            w.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); w.setBackground(a.shape(WARN_BG, 10)); a.content.addView(w, a.lp()); a.space(a.content, 6);
        }
        // a stage with parts of its own in the type's model (model.json tree)
        if (CabinetScreen.stagesInModel(a).contains(st)) a.btn(a.content, "Show stage in 3D", () -> CabinetScreen.openStage(a, st), false);
        if (s.wireList.isEmpty() && progress.ends + progress.special > 0) {
            a.btn(a.content, "Wiring of conductors", () -> WireByWireScreen.open(a, "pstage:" + st), true); a.space(a.content, 6);
        }
        Map<String, ContentValues> rows = rows(a);
        Set<String> absent = prof.absent(a.db, a.cabinet), covered = new HashSet<>();
        for (CabinetProfile.Stage x : prof.stages) for (TypePackage.Mark m : x.marks) covered.add(m.part());
        for (String code : s.cards) {
            TypePackage.Mark m = prof.mark(code);
            if (!present(a, m, code, absent)) continue;
            // equipment installed at an earlier stage: here it opens for its connections
            if (m != null && "device".equals(m.card) && m.stage != st) { a.btn(a.content, code + (WiresScreen.deviceName(a, code).isEmpty() ? "" : " · " + WiresScreen.deviceName(a, code)), () -> openFromList(a, code), false); continue; }
            objectCard(a, prof, st, code, rows);
        }
        Map<String, List<TypePackage.Mark>> units = new java.util.LinkedHashMap<>();
        boolean equipment = false;
        for (TypePackage.Mark m : s.marks) {
            if (s.cards.contains(m.code) || !present(a, m, m.code, absent)) continue;
            if ("device".equals(m.card)) {
                // a device is a button to its own card even when it names its composition row (part — the synonym of the row)
                if (!equipment) a.caption(a.content, "Equipment · precise configuration");
                equipment = true;
                a.btn(a.content, m.code + " · " + WiresScreen.deviceName(a, m.code), () -> openFromList(a, m.code), false);
                continue;
            }
            ContentValues part = m.part().isEmpty() ? null : rows.get(m.part());
            String unit = part == null ? "" : assemblyOf(a, part);
            if (s.cards.contains(unit)) {
                // the details of a unit assembled here are listed under it; of a unit assembled later — on its card
                TypePackage.Mark u = prof.mark(unit);
                if (u != null && u.stage == st && "position".equals(m.card)) { if (!units.containsKey(unit)) units.put(unit, new ArrayList<>()); units.get(unit).add(m); }
                continue;
            }
            if (part != null) { LinearLayout c = a.card(a.content); fillPart(a, c, part); }
            else objectCard(a, prof, st, m.code, rows);
        }
        for (Map.Entry<String, List<TypePackage.Mark>> u : units.entrySet()) elements(a, prof, u.getKey(), u.getValue(), rows, covered);
        reference(a, prof, s.reference, rows);
        if (!s.norms.isEmpty()) { a.caption(a.content, "SB specifications"); LinearLayout c = a.card(a.content); for (String n : s.norms) a.label(c, n); }
        if (!s.wireList.isEmpty()) {
            List<ContentValues> wires = new ArrayList<>(); Map<Long, Integer> att = new HashMap<>();
            for (ContentValues w : a.db.wires(a.cabinet)) { int ends = prof.ends(w, st - 1); if (ends != 0) { wires.add(w); att.put(Db.id(w), ends); } }
            a.caption(a.content, s.wireList);
            WiresScreen.renderNodeWires(a, wires, att, Arrays.asList((prof.pkg == null ? Db.GROUND_PREFIXES : prof.pkg.ground).split(",")));
        }
    }

    /** «на этапе 1», «на этапах 1–5», «на этапах 1, 3». */
    static String stages(List<Integer> n) {
        if (n.size() == 1) return "during phase " + n.get(0);
        boolean run = n.size() > 2;
        for (int k = 1; k < n.size(); k++) if (n.get(k) != n.get(k - 1) + 1) run = false;
        return "phases " + (run ? n.get(0) + "–" + n.get(n.size() - 1) : TextUtils.join(", ", n));
    }

    /** A card or mark of this cabinet: a node of its tree, or a mark of a row it has (a car variant may lack one). */
    private static boolean present(MainActivity a, TypePackage.Mark m, String code, Set<String> absent) {
        // a device's part only names its composition row: whether it is in this cabinet is its node of the tree
        if (m == null || m.node.isEmpty() && (m.part().isEmpty() || "device".equals(m.card))) return a.db.findNode(a.cabinet, code) >= 0;
        return !absent.contains(code);
    }

    /** The composition rows of the cabinet by their key. */
    static Map<String, ContentValues> rows(MainActivity a) {
        Map<String, ContentValues> out = new HashMap<>();
        for (ContentValues p : a.db.allParts(a.cabinet)) if (!s(p, "source_key").isEmpty()) out.put(s(p, "source_key"), p);
        return out;
    }

    static String assemblyOf(MainActivity a, ContentValues part) { return s(a.db.one("assemblies", part.getAsLong("assembly_id")), "name"); }

    /** The «Установлено» marks of the details of one assembly unit (positions of its composition), in the package's order. */
    static List<String> elementCodes(MainActivity a, CabinetProfile prof, String unit, Map<String, ContentValues> rows) {
        List<String> out = new ArrayList<>();
        for (CabinetProfile.Stage x : prof.stages) for (TypePackage.Mark m : x.marks) {
            ContentValues p = m.part().isEmpty() || !"position".equals(m.card) ? null : rows.get(m.part());
            if (p != null && unit.equals(assemblyOf(a, p))) out.add(m.code);
        }
        return out;
    }

    /** Card of a mark or a node of the stage: opens it (unless it has no page of its own), carries its mark when it is this stage's. */
    private static void objectCard(MainActivity a, CabinetProfile prof, int st, String code, Map<String, ContentValues> rows) {
        TypePackage.Mark m = prof.mark(code);
        String title = m == null ? code : m.title;
        boolean opens = m == null || !"none".equals(m.card);
        LinearLayout c = a.card(a.content);
        c.addView(withMore(a, a.text(title + (opens ? "  ›" : ""), 18, INK, true), code, title, () -> WiresScreen.objectRemark(a, code, title, "")));
        if (m != null && !m.note.isEmpty()) a.label(c, m.note);
        if (opens) c.setOnClickListener(v -> openFromList(a, code));
        c.setOnLongClickListener(v -> { WiresScreen.objectRemark(a, code, title, ""); return true; });
        if (m != null && m.stage == st) { c.addView(installToggle(a, code, m.assembly(), "")); return; }
        List<String> el = elementCodes(a, prof, code, rows);
        int on = 0;
        for (String e : el) if (a.db.objectInstalled(a.cabinet, e)) on++;
        if (!el.isEmpty()) a.label(c, ("panel".equals(prof.card(code)) ? "Panel Elements are installed: " : "Elements installed: ") + on + " of " + el.size() + " · open ›");
    }

    /**
     * Details of one assembly with an «Установлено» each (owner 23.10.2026), then the rest of its composition as a
     * reference list: screws, washers, nuts and rivets are counted by the kit, not marked row by row.
     */
    private static void elements(MainActivity a, CabinetProfile prof, String unit, List<TypePackage.Mark> marks, Map<String, ContentValues> rows, Set<String> covered) {
        int on = 0;
        for (TypePackage.Mark m : marks) if (a.db.objectInstalled(a.cabinet, m.code)) on++;
        a.caption(a.content, "Elements · installed " + on + " of " + marks.size());
        for (TypePackage.Mark m : marks) { LinearLayout c = a.card(a.content); fillPart(a, c, rows.get(m.part())); }
        List<String> names = new ArrayList<>();
        for (ContentValues p : a.db.allParts(a.cabinet))
            if (unit.equals(assemblyOf(a, p)) && !covered.contains(s(p, "source_key")) && prof.notApplied(s(p, "source_key")).isEmpty())
                names.add(s(p, "name") + " — " + fmt(Db.d(p, "required")) + " " + s(p, "unit"));
        if (names.isEmpty()) return;
        a.caption(a.content, "Reference · hardening, without marks");
        a.label(a.content, TextUtils.join("\n", names));
    }

    /** Fasteners, contacts and materials of the cabinet specification: name and quantity, no marks. */
    private static void reference(MainActivity a, CabinetProfile prof, List<String> keys, Map<String, ContentValues> rows) {
        List<String> lines = new ArrayList<>();
        for (String k : keys) { ContentValues p = rows.get(k); if (p != null) lines.add((s(p, "pos").isEmpty() ? "" : "Pos. " + s(p, "pos") + " — ") + s(p, "name") + " — " + fmt(Db.d(p, "required")) + " " + s(p, "unit")); }
        if (lines.isEmpty()) return;
        a.caption(a.content, "Hardening and materials · reference, without marks");
        LinearLayout c = a.card(a.content); a.label(c, TextUtils.join("\n", lines));
        c.addView(a.text("Number - for the entire specification control" + (prof.pkg == null ? "" : " " + prof.pkg.designation), 14, SUB, false));
    }

    /** Search returns physical destinations rather than an unrelated table of wires. */
    static void fillCabinetSearch(MainActivity a, LinearLayout box, MainActivity.Snapshot snap) {
        box.removeAllViews();
        String query = search.trim();
        if (query.isEmpty()) return;
        a.caption(box, "What to Open");
        int count = 0;
        for (ContentValues n : snap.nodes) {
            String code = s(n, "name");
            if(code.startsWith("LA.A01.X")&&a.db.partsForObject(a.cabinet,code).isEmpty()&&Db.attached(snap.wires,Collections.singletonList(code)).isEmpty())continue;
            String h = Wiring.upper(code + " " + WiresScreen.deviceName(a, code) + " " + WiresScreen.deviceModel(a, code));
            boolean matches = true;
            for (String token : Wiring.upper(query).split("\\s+")) if (!h.contains(token)) matches = false;
            if (!matches) continue;
            a.btn(box, code + (WiresScreen.deviceName(a, code).isEmpty() ? "" : " · " + WiresScreen.deviceName(a, code)) + " ›", () -> openFromList(a, code), false);
            count++;
        }
        int connectionMatches = 0;
        for (ContentValues w : snap.wires) {
            if (!WiresScreen.searchMatches(w, query)) continue;
            connectionMatches++;
            if (connectionMatches > 30) continue;
            String q = Wiring.upper(query);
            boolean chooseB = !q.contains(Wiring.upper(s(w, "from_point"))) && q.contains(Wiring.upper(s(w, "to_point")));
            String target = s(w, chooseB ? "to_point" : "from_point");
            if (!Wiring.isRealPoint(target)) {
                chooseB = !chooseB;
                target = s(w, chooseB ? "to_point" : "from_point");
            }
            if (!Wiring.isRealPoint(target)) {
                a.btn(box, WiresScreen.designation(w) + " · " + Wiring.kindLabel(s(w, "kind")) + " ›", () -> { a.page = "wires"; a.node = -1; a.wireSearch = WiresScreen.designation(w); a.render(); }, false);
            } else {
                String destination = target;
                a.btn(box, WiresScreen.designation(w) + " · " + WiresScreen.endText(w, !chooseB) + " ↔ " + WiresScreen.endText(w, chooseB) + " ›", () -> WiresScreen.openContact(a, destination, Db.id(w)), false);
            }
        }
        if (connectionMatches > 30) a.label(box, "Found " + connectionMatches + " please specify the contact or designation (first 30)).");
        if (count + connectionMatches == 0) a.label(box, "No matches. Try a designator, name or contact number.");
    }

    static void renderRemaining(MainActivity a) {
        a.push("remaining");
    }

    static void renderRemainingList(MainActivity a) {
        a.title(a.content, "Remaining work");
        MainActivity.Snapshot snap = a.new Snapshot();
        Map<Long, Integer> represented = new HashMap<>();
        a.caption(a.content, "Contacts and operations");
        for (ContentValues n : snap.nodes) {
            if (!snap.kids(Db.id(n)).isEmpty()) continue;
            for (Map.Entry<Long, Integer> entry : Db.attached(snap.wires, snap.prefixes(Db.id(n))).entrySet())
                represented.put(entry.getKey(), represented.getOrDefault(entry.getKey(), 0) | entry.getValue());
            int[] st = snap.stats(Db.id(n));
            if (st[3] > 0) a.btn(a.content, s(n, "name") + " · still " + st[3] + " ›", () -> {
                openFromList(a, s(n, "name")); a.section = "wires"; a.nodeWireFilter = "left"; a.render();
            }, false);
        }
        boolean extraHeading = false;
        for (ContentValues wire : snap.wires) {
            Wiring.State state = Db.state(wire);
            int shown = represented.getOrDefault(Db.id(wire), 0);
            boolean missing = state.needA && !state.doneA && (shown & 1) == 0
                    || state.needB && !state.doneB && (shown & 2) == 0
                    || !state.sleevesComplete() && shown == 0;
            if (!missing) continue;
            if (!extraHeading) {
                a.caption(a.content, "Other locations and special operations");
                a.label(a.content, "The items on the statement without a separate card. No backup space is made up.");
                extraHeading = true;
            }
            WiresScreen.wireCard(a, a.content, wire, Collections.emptyList());
        }
        a.caption(a.content,"Pending installation");
        CabinetProfile prof=CabinetWork.route(a.db,a.cabinet);
        if(prof==null){for(String code:CabinetWork.functionalObjects(a.db,a.cabinet))if(!a.db.objectInstalled(a.cabinet,code))a.btn(a.content,a.db.objectLabel(a.cabinet,code)+" ›",()->openObject(a, code),false);}
        else{Set<String> absent=prof.absent(a.db,a.cabinet);
            for(CabinetProfile.Stage s:prof.stages)for(TypePackage.Mark m:s.marks)if(!absent.contains(m.code)&&!a.db.objectInstalled(a.cabinet,m.code))a.btn(a.content,a.db.objectLabel(a.cabinet,m.code)+" ›",()->openObject(a, m.code),false);}
        a.label(a.content, "The marks refer to the lines available. The completeness of the factory documentation is not confirmed.");
    }

    /** A mark of «Не выполнено»: its node, or the stage that carries a composition row. */
    private static void openObject(MainActivity a, String code) {
        CabinetProfile prof=CabinetWork.route(a.db,a.cabinet);TypePackage.Mark m=prof==null?null:prof.mark(code);
        if(code.startsWith("BOM|")&&m!=null){openStage(a,m.stage);return;}
        openFromList(a, code);
    }

    static void openHandbookNode(MainActivity a, String name) {
        long id = a.db.findNode(a.cabinet, name);
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        String card = prof == null ? "" : prof.card(name);
        if (id >= 0) {
            // an assembly unit or a panel opens on its composition, equipment and connectors on their wires
            a.node = id; a.page = "nodes"; a.section = ("unit".equals(card)||"panel".equals(card)||name.startsWith("Панель в сборе"))?"parts":"wires"; a.sectionAuto = true; a.nodeWireFilter = "all"; a.partFilter = "all"; a.highlightWire = -1;
            a.pinSearch=null; a.otherFilter = ""; a.wireShow = PAGE; a.render();
        } else if("none".equals(card)){a.page="stage";a.node=-1;a.stage=prof.mark(name).stage;a.render();} else WiresScreen.openDevice(a, name);
    }

    static void nodeRow(MainActivity a, MainActivity.Snapshot snap, ContentValues n, int stage) {
        long id = Db.id(n);
        int[] st = snap.stats(id);
        LinearLayout l = a.card(a.content);
        LinearLayout r = a.row();
        String nodeName = s(n, "name");
        String deviceName = WiresScreen.deviceName(a, nodeName);
        String shownName = CabinetWork.panelLabel(nodeName) + (deviceName.isEmpty() ? "" : " · " + deviceName);
        r.addView(a.text((stage > 0 ? stage + ". " : "") + shownName, 17, INK, true), a.weight());
        a.addBadge(r, a.text("›",22,SUB,true));l.addView(r);
        if(CabinetWork.functional(nodeName))a.label(l,a.db.objectInstalled(a.cabinet,nodeName)?"Installed":"Pending installation");
        if(st[4]>0)a.label(l,"Not connected: "+st[3]+" pending");
        l.setOnClickListener(v -> { a.node = id; a.section = "wires"; a.sectionAuto = true; a.nodeWireFilter = "all"; a.partFilter = "all"; a.highlightWire = -1; a.pinSearch=null; a.otherFilter = ""; a.wireShow = WiresScreen.CARD_PAGE; a.render(); });
    }

    static void addNode(MainActivity a, long parent) {
        LinearLayout f = a.form();
        EditText name = a.field(f, "Node/device name (e.g)", "", false, false);
        CabinetGuard target=new CabinetGuard(a);
        String expected=parent<0?null:CabinetGuard.fingerprint(a.db.one("assemblies",parent));
        AlertDialog dialog=a.sheet(new AlertDialog.Builder(a).setTitle(parent < 0 ? "New stage / knot" : "New knot inside")
                .setView(f).setNegativeButton("Cancel", null).setPositiveButton("Add", null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if (str(name).isEmpty()) { name.setError("Enter name"); return; }
            if (!target.apply(a,()->{
                if (parent>=0) CabinetGuard.sameRow(a.db,"assemblies",parent,a.cabinet,expected);
                if (a.db.findNode(a.cabinet,str(name))>=0)
                    throw new IllegalArgumentException("That's the name already in this cabinet.");
                AssemblyRemoval.checkName(a.db,a.cabinet,str(name));
                a.db.addNode(a.cabinet,parent,str(name),800,"","");
            })) return;
            dialog.dismiss();
            a.render();
        });
    }

    static void editNode(MainActivity a, ContentValues n) {
        LinearLayout f = a.form();
        EditText name = a.field(f, "Name", s(n, "name"), false, false);
        EditText hint = a.field(f, "A clue (what is done at the stage))", s(n, "hint"), false, true);
        EditText match = a.field(f, "Additional symbols for equipment for connections (by decimal place, e.g. JH, 9 - 9)", s(n, "match_prefixes"), false, false);
        a.label(f, "The knot connections are searched by its name and by these symbols.");
        CabinetGuard target=new CabinetGuard(a);
        AlertDialog dlg = a.sheet(new AlertDialog.Builder(a).setTitle("Assembly").setView(a.scroll(f))
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null)
                .setNeutralButton("Add Add Add", (d, w) -> {
                    if (target.current(a)) addNode(a, Db.id(n));
                    else a.toast("Open the cabinet again.");
                }));
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                target.write(a,()->target.editAssembly(a,n,str(name),str(hint),str(match)));
                dlg.dismiss();
                if (a.undoLabel!=null) showUndo(a);
                a.render();
            } catch (IllegalStateException | IllegalArgumentException e) {
                name.setError(e.getMessage());
            } catch (android.database.sqlite.SQLiteException e) {
                name.setError("Change not saved. Check the space.");
            }
        });
        Button del = a.button("Remove Node", () -> {
            dlg.dismiss();
            AssemblyRemoval.confirm(a,target,n);
        }, false);
        del.setTextColor(BAD); del.setBackground(a.shape(BAD_BG, 10));
        LinearLayout.LayoutParams prm = a.lp(); prm.topMargin = a.dp(10); f.addView(del, prm);
    }

    /** Reverts the journal line the fitter saw; says why when it cannot (already undone, the end changed since). */
    static Runnable undoAction(MainActivity a,ContentValues shown) {
        long id=Db.id(shown);
        String key=a.db.undoKey(a.cabinet,shown);
        return ()->{
            String label=undo(a,id,key);
            if (label!=null) {
                a.toast("Cancelled: "+label);
                a.undoLabel=null;
                a.undoId=-1;
            }
            a.render();
        };
    }

    private static String undo(MainActivity a,long entry,String key) {
        try {
            String label = a.db.undoMark(a.cabinet,entry,key);
            if (label == null) a.toast("This mark has already been cancelled.");
            return label;
        } catch (IllegalStateException e) { a.alert("Mark not cancelled", e.getMessage()); return null; }
    }

    /** Undo strip above the tab bar: the latest mark of this cabinet and one tap to revert it. */
    static void showUndo(MainActivity a) {
        ContentValues last = a.db.lastUndoable(a.cabinet);
        a.undoId = last == null ? -1 : Db.id(last);
        a.undoKey=a.db.undoKey(a.cabinet,last);
        a.undoLabel = last == null ? null : (Db.b(last, "new_value") ? "Noted: " : "Cut: ") + a.db.objectLabel(a.cabinet, s(last, "label"));
        fillUndo(a);
    }

    static void fillUndo(MainActivity a) {
        if (a.undoBar == null) return;
        a.undoBar.removeAllViews();
        a.undoBar.setVisibility(a.undoLabel == null ? View.GONE : View.VISIBLE);
        if (a.undoLabel == null) return;
        // prototype .snack: a glass strip above the tabs that slides in once per new mark
        a.undoBar.setPadding(a.dp(16), a.dp(2), a.dp(4), a.dp(2)); a.undoBar.setBackground(CabinetScreen.glassPlate(a, 16)); a.undoBar.setElevation(a.dp(4));
        if (!a.undoLabel.equals(a.undoShown)) { a.undoShown = a.undoLabel; a.undoBar.setAlpha(0f); a.undoBar.setTranslationY(a.dp(24)); a.undoBar.animate().alpha(1f).translationY(0f).setDuration(300).start(); }
        // the contact is at the end of the label: it wraps, never «…», so two neighbouring contacts never read the same
        String detail = a.undoLabel;
        String summary = detail;
        if (a.narrowText() && detail.contains(" · ")) summary = detail.substring(0, detail.indexOf(" · "));
        TextView t = a.text(summary, a.narrowText() ? 12 : 14, Theme.INK, false);
        t.setContentDescription(detail);
        t.setOnClickListener(v -> a.alert("Last action", detail));
        t.setMinimumHeight(a.dp(48)); t.setGravity(android.view.Gravity.CENTER_VERTICAL);
        a.undoBar.addView(a.bounded(t, a.shortWindow() ? 48 : 76), a.weight());
        long shown=a.undoId;
        String key=a.undoKey;
        CabinetGuard target=new CabinetGuard(a);
        Button b = a.button("Undo", () -> {
            if (shown!=a.undoId || !target.current(a)) return;
            if (!key.equals(a.undoKey)) return;
            String label=undo(a,shown,key);
            a.undoLabel = null; a.undoId = -1;
            if (label != null) a.toast("Cancelled: " + label);
            if (label != null) WireByWireScreen.undone(a);
            a.render();
        }, false);
        b.setContentDescription("Undo last mark");
        b.setTextColor(Theme.INK); b.setTypeface(Theme.bold);
        if (!a.narrowText()) {
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(a.tint(R.drawable.ic_undo, Theme.INK), null, null, null);
            b.setCompoundDrawablePadding(a.dp(6));
        }
        b.setBackground(a.press(a.outlined(Theme.ELEVATED, Theme.LINE, 12), 12));
        a.undoBar.addView(b, new LinearLayout.LayoutParams(-2, -2));
    }

    /** Today's marks of this cabinet, newest first; the latest can be reverted repeatedly. */
    static void renderJournal(MainActivity a) {
        a.title(a.content, "Activity log");
        java.util.Calendar day = java.util.Calendar.getInstance();
        day.set(java.util.Calendar.HOUR_OF_DAY, 0); day.set(java.util.Calendar.MINUTE, 0); day.set(java.util.Calendar.SECOND, 0); day.set(java.util.Calendar.MILLISECOND, 0);
        List<ContentValues> log=a.db.markLog(a.cabinet,day.getTimeInMillis(),Integer.MAX_VALUE);
        a.label(a.content, "Changes to Today: " + log.size() + ". Cancellation returns previous state of last mark; the cancelled mark remains in the journal.");
        ContentValues undoable = a.db.lastUndoable(a.cabinet);
        if (undoable!=null) a.btn(a.content,"Undo last mark",undoAction(a,undoable),true);
        LinearLayout out = a.row();
        a.rowButton(out, "Export XLSX", () -> MoreScreen.createFile(a, MainActivity.EXPORT_JOURNAL_XLSX, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", PassportScreen.fileStem(a) + "-activity-log.xlsx"), false);
        a.rowButton(out, "Open log document", () -> DocsScreen.open(a, "FORM-11", ""), false);
        LinearLayout.LayoutParams op = a.lp(); op.topMargin = a.dp(6); a.content.addView(out, op);
        SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.ROOT);
        LinearLayout list = a.card(a.content);
        if (log.isEmpty()) a.label(list, "There were no marks today.");
        if (!log.isEmpty()) {
            int[] visible={0};
            Button more=a.button("Show more",()->{},false);
            Runnable append=()->{
                list.removeView(more);
                int limit=Math.min(log.size(),visible[0]+60);
                while (visible[0]<limit) {
                    ContentValues e=log.get(visible[0]++);
                    LinearLayout r = a.row(); r.setPadding(0, a.dp(4), 0, a.dp(4));
                    r.addView(a.text(time.format(new Date(e.getAsLong("at")))+"  ", 13, SUB, false), new LinearLayout.LayoutParams(-2,-2));
                    boolean on = Db.b(e, "new_value"), undo = e.getAsLong("undo_of") != null, undone = Db.b(e, "undone");
                    String who = s(e, "actor").isEmpty() ? "" : " · " + s(e, "actor");
                    // a reverted mark stays in the history: «отменено» on it, the undo as its own line with who and when
                    r.addView(a.text((undo ? "Cancel: " : on ? "✓ " : "○ ") + a.db.objectLabel(a.cabinet, s(e, "label")) + (undone ? " · cancelled" : "") + who, 14, undo || undone ? SUB : on ? OK : INK, false), a.weight());
                    list.addView(r);
                }
                if (limit<log.size()) {
                    more.setText("Show More · "+limit+" of "+log.size());
                    list.addView(more,a.lp());
                }
            };
            more.setOnClickListener(v->append.run());
            append.run();
        }
        // parameters corrected at the cabinet (length, section, mark…) and by imports: newest first, was → now
        List<ContentValues> fixes = a.db.corrections(a.cabinet);
        a.caption(a.content, "Correction of parameters");
        LinearLayout fx = a.card(a.content);
        if (fixes.isEmpty()) a.label(fx, "No corrections.");
        SimpleDateFormat stamp = new SimpleDateFormat("dd.MM HH:mm", Locale.ROOT);
        // the fitter reads the wire or the position, not the internal row key (that stays for the engineer) — audit Н8
        Map<String, String> names = new HashMap<>();
        if (!MoreScreen.engineering(a)) {
            for (ContentValues w : a.db.wires(a.cabinet)) names.put(Db.wireKey(w), Db.designation(w));
            for (ContentValues p : a.db.allParts(a.cabinet)) names.put(s(p, "source_key"), "Pos. " + s(p, "pos") + " · " + s(p, "name"));
        }
        for (int i = fixes.size() - 1; i >= 0 && i >= fixes.size() - 100; i--) {
            ContentValues e = fixes.get(i);
            String what = names.containsKey(s(e, "row_key")) ? names.get(s(e, "row_key")) : s(e, "row_key");
            fx.addView(a.text(stamp.format(new Date(e.getAsLong("at"))) + " · " + what + " · " + fieldName(s(e, "field")) + ": "
                    + (s(e, "old_value").isEmpty() ? "—" : s(e, "old_value")) + " → " + (s(e, "new_value").isEmpty() ? "—" : s(e, "new_value")), 14, INK, false));
            fx.addView(a.text(s(e, "reason"), 13, SUB, false));
        }
    }

    /** Column of the corrections journal as the fitter calls it. */
    static String fieldName(String field) {
        switch (field) {
            case "length": return "Length";
            case "section": return "Cross-section";
            case "cable_mark": return "Make";
            case "termin_a": return "The tip from where";
            case "termin_b": return "The tip is where";
            case "note": return "Note";
            case "done_a": return "Start Mark";
            case "done_b": return "End Mark";
            default: return field;
        }
    }

    // ================================================================ parts

    static void renderInstallation(MainActivity a, String code) {
        boolean generic=!a.db.dictated(a.cabinet);
        // Generic models: each root assembly is one "Сборка выполнена" milestone, nothing inferred.
        boolean rootNode=generic&&a.node>=0&&a.db.one("assemblies",a.node).getAsLong("parent_id")==null&&code.equals(s(a.db.one("assemblies",a.node),"name"));
        CabinetProfile prof=CabinetWork.route(a.db,a.cabinet);boolean unit=prof!=null&&prof.assembly(code);
        if(generic?!rootNode:!CabinetWork.functional(code)&&!unit)return;
        a.content.addView(installToggle(a,code,rootNode||unit,""));
    }
    /**
     * Installation mark (owner 24.10.2026): «Установлено» is one tap, the undo strip reverts it; clearing a mark and the
     * assembly milestone «Сборка выполнена» ask first. Every change is journaled under the position's name.
     */
    static Button installToggle(MainActivity a,String code,boolean assembly,String suffix) {
        boolean done=a.db.objectInstalled(a.cabinet,code);
        CabinetGuard target=new CabinetGuard(a);
        long shownNode=a.db.findNode(a.cabinet,code);
        Runnable apply=()->{
            boolean changed=target.apply(a,()->{
                if (a.db.findNode(a.cabinet,code)!=shownNode || a.db.objectInstalled(a.cabinet,code)!=done)
                    throw new IllegalStateException("Position or mark changed. Check it again.");
                a.db.setObjectInstalled(a.cabinet,code,!done);
            });
            if (changed) showUndo(a);
            a.render();
        };
        String confirm=assembly?"Confirm assembly":"Confirm installation", name=a.db.objectLabel(a.cabinet,code);
        // «Сборка выполнена» says which of its elements are not marked yet; the fitter may still confirm (audit В6)
        String missing="";
        CabinetProfile prof=assembly&&!done?CabinetWork.route(a.db,a.cabinet):null;
        if(prof!=null){List<String> el=elementCodes(a,prof,code,rows(a));int off=0;for(String e:el)if(!a.db.objectInstalled(a.cabinet,e))off++;
            if(off>0)missing="\n\nNot marked \"Accided\" at element: "+off+" of "+el.size()+". You can confirm it, check it out.";}
        String more=missing;
        return a.toggle((done?(assembly?"Assembly complete":"Installed"):assembly?confirm:"Mark: Established")+suffix,done,()->{
            if(!done&&!assembly){apply.run();return;}
            a.confirm(done?"Clear mark?":confirm+"?",name+(done?": mark to be removed and recorded in the journal.":": mark to be recorded in the installation log."+more),done?"Clear mark":confirm,apply);
        });
    }
    static void renderNodeParts(MainActivity a, List<ContentValues> parts) {
        for(ContentValues p:parts){LinearLayout c=a.card(a.content);fillPart(a, c,p);}
        if(parts.isEmpty())a.label(a.content,"No individual composition is identified by source.");
    }

    /**
     * The card's title with a visible «⋮» (fitter-hmi: «удержанием или ⋮»; the hold stays as a shortcut): a remark, and
     * «Показать в 3D» when the cabinet model has the object — otherwise the menu says it is not in the model.
     */
    static LinearLayout withMore(MainActivity a, android.view.View title, String code, String what, Runnable remark) {
        LinearLayout head=a.row();head.addView(title,a.weight());
        Button more=a.button("⋮",()->{
            List<String> names=new ArrayList<>();List<Runnable> acts=new ArrayList<>();
            names.add("Comment…");acts.add(remark);
            boolean placed=false;
            if(CabinetModelRepository.installed(a))try{placed=!CabinetScreen.cardNodes(a,CabinetModelRepository.scene(a),code).isEmpty();}catch(UdxModelRepository.Missing ignored){}
            if(placed){names.add("Show in 3D ›");acts.add(()->CabinetScreen.showInModel(a,code));}
            else{names.add("3D model isn't here.");acts.add(()->{});}
            a.choose(what,names,acts);
        },false);
        more.setPadding(0,0,0,0);more.setContentDescription("Actions: "+what);
        head.addView(more,new LinearLayout.LayoutParams(a.dp(56),a.dp(56)));
        return head;
    }

    static void fillPart(MainActivity a, LinearLayout c,ContentValues p) {
        c.removeAllViews();
        String what="Pos. "+s(p,"pos")+" · "+s(p,"designation")+" · "+s(p,"name");
        c.addView(withMore(a,a.text("Pos. "+s(p,"pos")+" · "+s(p,"designation"),13,SUB,true),CabinetWork.partCode(a.db,a.cabinet,p),what,
                ()->WiresScreen.objectRemark(a,CabinetWork.partCode(a.db,a.cabinet,p),what,fmt(Db.d(p,"required"))+" "+s(p,"unit"))));
        // hold the card: a remark on this position (wrong part, holes…)
        c.setOnLongClickListener(v->{WiresScreen.objectRemark(a,CabinetWork.partCode(a.db,a.cabinet,p),"Pos. "+s(p,"pos")+" · "+s(p,"designation")+" · "+s(p,"name"),fmt(Db.d(p,"required"))+" "+s(p,"unit"));return true;});
        c.addView(a.text(s(p,"name"),16,INK,true));
        CabinetProfile prof=CabinetWork.route(a.db,a.cabinet);
        String notApplied=prof==null?"":prof.notApplied(s(p,"source_key"));
        if(!notApplied.isEmpty())c.addView(a.text(notApplied,13,SUB,false));
        a.label(c,"Required "+fmt(Db.d(p,"required"))+" "+s(p,"unit")+(s(p,"part_type").isEmpty()?"":" · "+s(p,"part_type")));
        String code=CabinetWork.partCode(a.db,a.cabinet,p);
        // the row's own mark of the route; a row not applied to the product is kept in the data, never marked
        if(notApplied.isEmpty()&&prof!=null&&prof.mark(code)!=null) {
            c.addView(installToggle(a,code,false,Db.d(p,"required")>1?" · total "+fmt(Db.d(p,"required"))+" "+s(p,"unit"):""));
            if("device".equals(prof.card(code))&&!code.startsWith("BOM|"))a.btn(c,code+" · Connections",()->openFromList(a, code),false);
        }
        if(!s(p,"note").isEmpty())a.label(c,s(p,"note"));
        if(MoreScreen.engineering(a)&&!s(p,"source_ref").isEmpty())c.addView(a.text("Source: "+s(p,"source_ref"),11,SUB,false));
        if(!"ok".equals(s(p,"verify")))c.addView(a.text("Check against the source",14,WARN,false));
    }

    static String passportInfo(MainActivity a, long part) {
        List<ContentValues> items = a.db.rows("passport_items", "part_id=?", new String[]{"" + part}, null, null);
        if (items.isEmpty()) return "";
        int[] sc = a.db.serialCounts(items.get(0));
        if (!Db.b(items.get(0), "serial_mode")) return "No number in passport";
        return "Number in passport " + (sc[0] + sc[1]) + "/" + (sc[0] + sc[1] + sc[2]);
    }

    static void editPart(MainActivity a, ContentValues old) {
        CorrectionForm form=new CorrectionForm(a,CorrectionForm.Kind.PART,old);
        LinearLayout f = a.form();
        EditText pos = a.field(f, "Specification item", old == null ? "" : s(old, "pos"), false, false);
        EditText des = a.field(f, "Symbol", old == null ? "" : s(old, "designation"), false, false);
        EditText name = a.field(f, "Name", old == null ? "" : s(old, "name"), false, true);
        EditText type = a.field(f, "Type (Child. / Standard. / Other.sed. / Mat.)", old == null ? "" : s(old, "part_type"), false, false);
        EditText unit = a.field(f, "Unit of measurement", old == null ? "pcs" : s(old, "unit"), false, false);
        EditText req = a.field(f, "Required by specification", old == null ? "" : fmt(Db.d(old, "required")), true, false);
        EditText got = a.field(f, "Received from warehouse", old == null ? "0" : fmt(Db.d(old, "received")), true, false);
        EditText mnt = a.field(f, "Installation", old == null ? "0" : fmt(Db.d(old, "mounted")), true, false);
        EditText note = a.field(f, "Note", old == null ? "" : s(old, "note"), false, false);
        boolean inPass = old != null && !a.db.rows("passport_items", "part_id=?", new String[]{"" + Db.id(old)}, null, "1").isEmpty();
        CheckBox pass = new CheckBox(a); pass.setText("Entered technology passport"); pass.setChecked(inPass); pass.setTextSize(15); f.addView(pass);
        Spinner verify = verifySpinner(a,f,old==null?ImportModel.V_NOSRC:s(old,"verify"));
        if (old != null && !s(old, "source_file").isEmpty())
            a.label(f, "Source: " + s(old, "source_file") + ", line " + s(old, "source_row") + (s(old, "source_ref").isEmpty() ? "" : ", " + s(old, "source_ref")));
        AlertDialog.Builder bld = new AlertDialog.Builder(a).setTitle(old == null ? "New Position" : "Position of the composition").setView(a.scroll(f))
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null);
        AlertDialog dlg = bld.create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                if (str(name).isEmpty()) throw new IllegalArgumentException("Give me the name.");
                String r = ImportModel.decimal(str(req), "Required"), g = ImportModel.decimal(str(got), "Received"), m = ImportModel.decimal(str(mnt), "Installation");
                if (r.isEmpty()) throw new IllegalArgumentException("Please indicate the number required");
                ContentValues cv = new ContentValues();
                cv.put("pos", str(pos)); cv.put("designation", str(des)); cv.put("name", str(name)); cv.put("part_type", str(type));
                cv.put("unit", str(unit).isEmpty() ? "pcs" : str(unit)); cv.put("required", Double.parseDouble(r));
                cv.put("received", g.isEmpty() ? 0 : Double.parseDouble(g)); cv.put("mounted", m.isEmpty() ? 0 : Double.parseDouble(m));
                cv.put("note", str(note)); cv.put("verify", verifyValue(verify));
                if (form.apply(()->{
                    long id;
                    if (old==null) {
                        cv.put("cabinet_id",a.cabinet);
                        cv.put("assembly_id",a.node);
                        id=a.db.insert("parts",cv);
                    } else { id=Db.id(old); a.db.editEngineering("parts",id,cv); }
                    if (inPass!=pass.isChecked()) {
                        a.db.setPartInPassport(a.cabinet,a.db.one("parts",id),pass.isChecked());
                        if (!pass.isChecked() && !a.db.rows("passport_items","part_id=?",
                                new String[]{""+id},null,"1").isEmpty())
                            throw new IllegalStateException("The position has factory numbers.");
                    }
                })) { dlg.dismiss(); a.render(); }
            } catch (IllegalArgumentException ex) { a.toast(ex.getMessage()); }
        }));
        form.show(dlg,f);
    }

    static Spinner verifySpinner(MainActivity a, LinearLayout f, String current) {
        a.label(f, "Status of reference document verification");
        Spinner sp = new Spinner(a);
        sp.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, new String[]{"Check", "Check against the source", "No source"}));
        sp.setSelection(ImportModel.V_CHECK.equals(current) ? 1 : ImportModel.V_NOSRC.equals(current) ? 2 : 0);
        f.addView(sp, a.lp()); a.space(f, 8);
        return sp;
    }
    static String verifyValue(Spinner sp) {
        int i = sp.getSelectedItemPosition();
        return i == 1 ? ImportModel.V_CHECK : i == 2 ? ImportModel.V_NOSRC : ImportModel.V_OK;
    }

    // ================================================================ node check

    static void renderCheck(MainActivity a, MainActivity.Snapshot snap, List<String> pre) {
        Set<Long> ids = snap.subtree(a.node);
        List<String> shortage = new ArrayList<>(), notMounted = new ArrayList<>(), verify = new ArrayList<>(), unfinished = new ArrayList<>();
        for (ContentValues p : snap.parts) {
            if (!ids.contains(p.getAsLong("assembly_id"))) continue;
            String n = (s(p, "pos").isEmpty() ? "" : "pos. " + s(p, "pos") + " ") + s(p, "name");
            if (!Db.received(p)) shortage.add(n + " — no " + fmt(Db.shortage(p)) + " " + s(p, "unit"));
            if (!Db.mounted(p)) notMounted.add(n + " — still " + fmt(Db.toMount(p)) + " " + s(p, "unit"));
            if (!"ok".equals(s(p, "verify"))) verify.add("Parts list: " + n);
        }
        Map<Long, Integer> att = Db.attached(snap.wires, pre);
        for (ContentValues w : snap.wires) {
            Integer ends = att.get(Db.id(w));
            if (ends == null) continue;
            if (Db.remainingAt(w, ends) > 0) {
                Wiring.State st = Db.state(w);
                List<String> todo = new ArrayList<>();
                if ((ends & 1) != 0 && st.needA && !st.doneA) todo.add(WiresScreen.endText(w, true));
                if ((ends & 2) != 0 && st.needB && !st.doneB) todo.add(WiresScreen.endText(w, false));
                if (!st.sleevesComplete()) todo.add(Wiring.sleeveLabel(s(w, "kind")).toLowerCase(Locale.ROOT) + (st.sleeves() > 1 ? " (" + st.sleevesDone() + " of " + st.sleeves() + ")" : "") + "?");
                unfinished.add(WiresScreen.designation(w) + ": " + TextUtils.join("; ", todo));
            }
            if (!"ok".equals(s(w, "verify"))) verify.add("Connect: " + WiresScreen.designation(w));
        }
        checkBlock(a, "Missing from warehouse", shortage, BAD);
        checkBlock(a, "Not installed", notMounted, WARN);
        checkBlock(a, "Uncompleted Disconnect Operations in this Node", unfinished, WARN);
        checkBlock(a, "Document verification required", verify, WARN);
        if (shortage.isEmpty() && notMounted.isEmpty() && unfinished.isEmpty())
            a.label(a.content, "All the loading items and operations of the subassembly have been completed.");
    }

    static void checkBlock(MainActivity a, String title, List<String> items, int color) {
        if (items.isEmpty()) return;
        LinearLayout l = a.card(a.content);
        LinearLayout r = a.row(); r.addView(a.text(title, 15, INK, true), a.weight()); a.addBadge(r, a.badge("" + items.size(), color, color == BAD ? BAD_BG : WARN_BG)); l.addView(r);
        a.space(l, 4);
        int n = 0;
        for (String s : items) { if (n++ >= 200) { a.label(l, "and then " + (items.size() - 200)); break; } TextView t = a.text("• " + s, 14, INK, false); l.addView(t); a.space(l, 3); }
    }
}
