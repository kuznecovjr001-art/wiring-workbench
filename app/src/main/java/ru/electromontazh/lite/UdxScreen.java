package ru.electromontazh.lite;

import android.content.ContentValues;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * "3D-модель" tab of a UD.X071–UD.X082 connector card. Composition and pins come from the database of the open
 * cabinet; the model only shows them. Selecting a part never changes marks.
 */
final class UdxScreen {
    static final String SECTION = "model3d";
    /** Painted grey of the cabinet top cover: the black housing and yellow label stay readable in both themes. */
    private static final int PANEL_GREY = 0xFF6B6E71;
    /** LA.A01.X sit in the control unit: a darker graphite keeps the RAL 7037 hood and the RAL 7032 inserts apart from the background. */
    private static final int UNIT_GRAPHITE = 0xFF3A3F45;

    private UdxScreen() {}

    static boolean has(String code) { return UdxModelRepository.isUdx(code); }

    static String selectionKey(MainActivity a,UdxModelManifest model) {
        return DisplayedMark.cabinetId(a.db.one("cabinets",a.cabinet))+"|"+model.connector+"|"+model.manifestHash;
    }

    static void render(MainActivity a, String code, List<ContentValues> parts, List<ContentValues> wires, Map<Long, Integer> att) {
        UdxModelManifest m = UdxModelRepository.manifest(a, code);
        String selection=m==null?"":selectionKey(a,m);
        if (m==null || !selection.equals(a.model3dSelection)) {
            a.model3dNode=""; a.model3dPos=""; a.model3dSelection=selection;
            a.view3d.connectorFace="iso";
            if (a.model3d!=null && code.equals(a.model3dCode)) release(a);
        }
        if (m == null) {
            a.label(a.content, "No detailed 3D model is available for " + code + ". Use the parts list or connection table.");
            a.btn(a.content, "Parts list", () -> { a.section = "parts"; a.render(); }, false);
            a.btn(a.content, "Connections", () -> { a.section = "wires"; a.render(); }, false);
            return;
        }
        if (m.nodes.isEmpty()) {
            a.label(a.content,"This connector package contains no 3D geometry. Use Parts list or Connections.");
            return;
        }
        String mismatch=UdxModelRepository.configMismatch(m,parts);
        if (mismatch!=null) {
            a.model3dNode=""; a.model3dPos="";
            a.content.addView(a.text("Model "+code+" does not match these parts. "+mismatch+". Verify the parts list against the source.",15,WARN,true));
            a.btn(a.content,"Parts list",()->{a.section="parts";a.render();},false);
            a.btn(a.content,"Connections",()->{a.section="wires";a.render();},false);
            return;
        }
        a.content.addView(a.text("3D · "+m.completenessLabel(),15,INK,true));
        a.content.addView(a.text(guide(m),14,WARN,true));
        for (String warning:m.warnings) {
            if (warning.startsWith("layout_unverified") && !"inserts_in_documented_slots".equals(m.layoutStatus)) continue;
            a.content.addView(a.text(UdxModelManifest.warningText(warning),14,WARN,false));
        }
        a.space(a.content,6);
        LinearLayout box=a.col();
        UdxModelViewer v=viewer(a,m,box);
        TwinPane pane=TwinPane.attach(a,box,v!=null,true);
        LinearLayout info=a.col();
        info.setTag("connector3d-details");
        LinearLayout slots=a.col();
        Runnable selected=()->{
            if (v!=null) v.cancelPendingPick();
            select(a,v,m,info,code,parts,wires,att);
            pane.reveal(info);
        };
        if (v!=null) {
            controls(a,v,m,pane.controls);
            v.setVisible(m.labelNodes(),a.model3dLabel);
            v.setListener(name->{
                UdxModelManifest.Node node=name==null?null:m.nodes.get(name);
                a.model3dPos=node==null?"":node.pos;
                a.model3dNode=node==null?"":node.name;
                slots(a,slots,m,parts,selected);
                selected.run();
            });
        }
        a.content.addView(slots,a.lp());
        slots(a,slots,m,parts,selected);
        a.space(a.content,6);
        a.content.addView(info,a.lp());
        select(a,v,m,info,code,parts,wires,att);
        a.label(a.content,summary(m));

        a.caption(a.content, "Model parts · tap to select");
        for (ContentValues p : parts) {
            UdxModelManifest.Component c = verified(m, p);
            String scene = c == null ? "not listed in the model" : c.sceneNodes > 0 ? "3D items: " + c.sceneNodes : UdxModelManifest.geometryText(c.geometryStatus);
            String pos = s(p, "pos");
            a.btn(a.content, "Pos. " + pos + " · " + s(p, "name") + " · " + fmt(Db.d(p, "required")) + " " + s(p, "unit") + "\n" + scene,
                    ()->{
                        a.model3dPos=pos;
                        a.model3dNode="";
                        slots(a,slots,m,parts,selected);
                        selected.run();
                    },false);
        }
    }

    private static String guide(UdxModelManifest m) {
        if ("inserts_in_documented_slots".equals(m.layoutStatus))
            return "Insert locations follow the connection table. Verify contacts against the source drawing.";
        return "Insert order and orientation are unverified. Use the connection table for contact assignments.";
    }

    private static String summary(UdxModelManifest m) {
        if (!m.summary.isEmpty())
            return m.summary.replace(" (owner_verified_omega)", "").replace(" (layout_unverified)", "");
        return "inserts_in_documented_slots".equals(m.layoutStatus)
                ? "Insert locations follow the documented slots. The connection table remains the source for pin assignments."
                : "This is a partial model. Check insert orientation and label placement against the source drawing.";
    }

    private static void controls(MainActivity a,UdxModelViewer viewer,UdxModelManifest m,LinearLayout parent) {
        boolean flip="-Y".equals(m.contactAxis);
        Map<String,android.widget.Button> faces=new java.util.HashMap<>();
        String[][] options={{"front","Contacts"},{"rear","Wire side"},
                {"iso","Isometric"},{"label",a.model3dLabel?"Hide label":"Show label"}};
        for (int i=0;i<options.length;i+=2) {
            LinearLayout row=new ActionRow(a);
            for (String[] choice:new String[][]{options[i],options[i+1]}) {
                if ("label".equals(choice[0]) && m.labelNodes().isEmpty()) continue;
                String view=flip && "front".equals(choice[0])?"rear":flip && "rear".equals(choice[0])?"front":choice[0];
                android.widget.Button button=a.button(choice[1],()->{
                    if ("label".equals(choice[0])) { a.model3dLabel=!a.model3dLabel; a.render(); }
                    else {
                        a.view3d.connectorFace=view;
                        viewer.preset(view);
                    }
                },false);
                if (!"label".equals(choice[0])) faces.put(view,button);
                button.setTextSize(14);
                button.setPadding(a.dp(6),a.dp(6),a.dp(6),a.dp(6));
                a.rowButton(row,button);
            }
            a.space(parent,5);
            parent.addView(row,a.lp());
        }
        viewer.bindFace(selected->faces.forEach((key,button)->{
            boolean active=key.equals(selected);
            button.setSelected(active);
            button.setTextColor(active?Theme.ON_STEEL:SUB);
            button.setBackground(a.press(active?a.shape(Theme.STEEL,14):a.outlined(CARD,Theme.LINE,14),14));
        }));
    }

    /** Shortcuts only for unique insert positions whose part codes match this connector's composition. */
    private static void slots(MainActivity a,LinearLayout panel,UdxModelManifest model,List<ContentValues> parts,Runnable select) {
        panel.removeAllViews();
        java.util.Map<String,UdxModelManifest.Node> unique=new java.util.TreeMap<>(Wiring::natCompare);
        java.util.Set<String> conflicts=new java.util.HashSet<>();
        for (UdxModelManifest.Node node:model.nodes.values()) {
            if (!"inserts".equals(node.group) || !"slot_from_pin_letters".equals(node.placement) || node.slot.isEmpty()) continue;
            if (unique.putIfAbsent(node.slot,node)!=null) conflicts.add(node.slot);
        }
        List<ConnectionTrace.Slot> layout=FieldVerifyScreen.slots(model);
        List<String[]> options=new ArrayList<>();
        for (UdxModelManifest.Node node:unique.values()) {
            if (conflicts.contains(node.slot) || uniqueLetters(layout,node.slot)==0) continue;
            boolean found=false;
            for (ContentValues part:parts) if (s(part,"pos").equals(node.pos) && verified(model,part)!=null) {
                found=true; break;
            }
            if (found) options.add(new String[]{node.name,node.slot});
        }
        if (options.isEmpty()) return;
        a.space(panel,6);
        panel.addView(a.text("Connection table",14,INK,true));
        panel.addView(a.chips(options.toArray(new String[0][]),a.model3dNode,key->{
            UdxModelManifest.Node node=model.nodes.get(key);
            if (node==null) return;
            a.model3dPos=node.pos;
            a.model3dNode=node.name;
            slots(a,panel,model,parts,select);
            select.run();
        }),a.lp());
    }

    static UdxModelManifest.Component verified(UdxModelManifest m, ContentValues p) { return UdxModelManifest.verified(m, p); }

    private static UdxModelViewer viewer(MainActivity a, UdxModelManifest m, LinearLayout box) {
        String why;
        if (!CabinetAssets.supports3d(a) || !UdxModelViewer.available()) why = "This device does not support 3D. Parts list and Connections are still available.";
        else try {
            if (a.model3d == null || !m.connector.equals(a.model3dCode)) {
                release(a);
                long t0 = android.os.SystemClock.uptimeMillis();
                ByteBuffer glb = UdxModelRepository.glb(a, m);
                // light theme: pale paper; the RAL 7032/7037 inserts of LA.A01.X keep a mid grey so they stay apart
                int bg = Theme.dark ? ("-Y".equals(m.contactAxis) ? UNIT_GRAPHITE : PANEL_GREY) : ("-Y".equals(m.contactAxis) ? 0xFFB9C0C8 : 0xFFE6EAEE);
                a.model3d = new UdxModelViewer(a, glb, bg);
                UdxModelViewer created=a.model3d;
                created.setHome(()->{
                    a.view3d.connectorFace="iso";
                    created.preset("iso");
                });
                created.preset(a.view3d.connectorFace);
                if ((a.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
                    android.util.Log.d("udx3d", m.connector + " open " + (android.os.SystemClock.uptimeMillis() - t0) + " ms, glb " + m.glbBytes + " B");
                a.model3dCode = m.connector;
            }
            UdxModelViewer v = a.model3d;
            if (v.surface.getParent() != null) ((ViewGroup) v.surface.getParent()).removeView(v.surface);
            box.addView(v.surface, new LinearLayout.LayoutParams(-1, -1));
            a.model3dShown = true;
            return v;
        } catch (UdxModelRepository.Missing e) { why = e.getMessage(); }
        catch (Throwable e) { release(a); why = "Could not open this 3D model. Parts list and Connections are still available."; }
        box.setBackgroundColor(CARD);
        box.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(16));
        box.addView(a.text(why, 15, INK, false));
        if (why.startsWith("Model unavailable")) a.btn(box, "Import connector 3D package (.zip)…", () -> MoreScreen.openFile(a, MainActivity.IMPORT_3D), false);
        return null;
    }

    static void release(MainActivity a) {
        a.cabinetLoad=null;
        a.shownCabinet="";
        if (a.model3d != null) { a.model3d.destroy(); a.model3d = null; a.model3dCode = ""; }
    }

    private static void select(MainActivity a, UdxModelViewer v, UdxModelManifest m, LinearLayout info, String code,
                               List<ContentValues> parts, List<ContentValues> wires, Map<Long, Integer> att) {
        info.removeAllViews();
        ContentValues part = null;
        for (ContentValues p : parts) if (s(p, "pos").equals(a.model3dPos)) part = p;
        UdxModelManifest.Component c = part == null ? null : verified(m, part);
        // a tapped piece is highlighted alone; a line chosen from the list lights all its pieces
        UdxModelManifest.Node tapped = c == null ? null : m.nodes.get(a.model3dNode);
        if (tapped != null && !tapped.pos.equals(c.pos)) tapped = null;
        if (v != null) { if (c == null) v.clearHighlight(); else v.highlight(tapped != null ? Collections.singletonList(tapped.name) : m.nodesOf(c.pos)); }
        LinearLayout card = a.card(info);
        if (part == null) {
            card.addView(a.text("Tap a part in the model or choose a row below.", 14, SUB, false));
            return;
        }
        card.addView(a.text(s(part, "name"), 17, INK, true));
        a.label(card, "Pos. " + s(part, "pos") + " · " + s(part, "designation") + " · required " + fmt(Db.d(part, "required")) + " " + s(part, "unit"));
        if (c == null) { card.addView(a.text("The parts list does not match the model. Highlighting is disabled.", 13, WARN, false)); }
        else {
            a.label(card, "3D: " + UdxModelManifest.geometryText(c.geometryStatus) + (c.sceneNodes > 0 ? " · 3D items: " + c.sceneNodes : ""));
            if (c.notInScene > 0) a.label(card, UdxModelManifest.spareText(c.notInScene));
            // The slot on a geometric pin describes the mesh, never an electrical address.
            TreeSet<String> slots = new TreeSet<>();
            List<ConnectionTrace.Slot> layout=FieldVerifyScreen.slots(m);
            boolean conflict=false;
            String placement = "";
            for (String name : m.nodesOf(c.pos)) {
                UdxModelManifest.Node x = m.nodes.get(name);
                if (tapped != null && x != tapped) continue;
                if ("inserts".equals(x.group) && "slot_from_pin_letters".equals(x.placement) && !x.slot.isEmpty()) {
                    int usable=uniqueLetters(layout,x.slot);
                    if (usable!=x.slot.length()) conflict=true;
                    if (usable>0) slots.add(x.slot);
                }
                if (placement.isEmpty() || !"slot_from_pin_letters".equals(x.placement)) placement=x.placement;
            }
            if (!slots.isEmpty()) {
                if (tapped!=null) a.label(card,"Selected insert " + tapped.slot + " · contact assignments from the wiring table");
                else a.label(card,"Insert positions: "+android.text.TextUtils.join(", ",slots)+" — "+UdxModelManifest.placementText("slot_from_pin_letters"));
            }
            String text = UdxModelManifest.placementText(placement);
            if (!text.isEmpty() && !"slot_from_pin_letters".equals(placement)) card.addView(a.text(text, 13, "geometric_only".equals(placement) || "tray_cavity_not_mapped".equals(placement) ? WARN : SUB, false));
            if (conflict) card.addView(a.text("The insert locations conflict. Verify the source drawing.",14,WARN,true));
            if (!slots.isEmpty()) {
                for (String slot : slots) pins(a, card,code,layout,slot,wires,att);
            }
        }
        if (!"ok".equals(s(part, "verify"))) card.addView(a.text("Check this parts list entry against the source.", 12, WARN, false));
        LinearLayout r=new ActionRow(a);
        a.rowButton(r,"Parts list",()->{a.section="parts";a.render();},false);
        a.rowButton(r,"Connections",()->{a.section="wires";a.render();},false);
        a.space(card, 6); card.addView(r);
    }

    /** The same insert rule applies to shortcuts, taps, BOM selections and the verification trace. */
    private static int uniqueLetters(List<ConnectionTrace.Slot> layout,String slot) {
        int n=0;
        for (int i=0;i<slot.length();i++)
            if (slot.equals(ConnectionTrace.insert(layout,slot.substring(i,i+1)).slot)) n++;
        return n;
    }

    private record Pin(String label,ContentValues wire,int side) { }

    /** Documented pins of one slot ("a" or "ef") from the wire table; nothing is inferred from geometry. */
    private static void pins(MainActivity a, LinearLayout card,String code,List<ConnectionTrace.Slot> layout, String slot, List<ContentValues> wires, Map<Long, Integer> att) {
        List<Pin> rows=new ArrayList<>();
        for (ContentValues w : wires) {
            Integer ends = att.get(Db.id(w));
            if (ends == null) continue;
            for (int side : new int[]{1, 2}) {
                if ((ends & side) == 0) continue;
                // The assembly mask may include children and additional designations of a different connector.
                if (!ConnectionTrace.code(code).equals(ConnectionTrace.code(s(w,side==1?"from_point":"to_point")))) continue;
                String pin = s(w, side == 1 ? "from_pin" : "to_pin");
                if (!slot.equals(ConnectionTrace.insert(layout,pin).slot)) continue;
                String other = WiresScreen.otherEnd(w, side);
                String label=pin+(other.isEmpty()?"":" → "+other);
                rows.add(new Pin(label,w,side));
            }
        }
        rows.sort((a1,b1)->Wiring.natCompare(a1.label(),b1.label()));
        a.label(card, "Contacts at insert " + slot + ": " + rows.size());
        LinearLayout list=a.col();
        card.addView(list,a.lp());
        pinPage(a,list,code,rows,0,new CabinetGuard(a));
    }

    private static void pinPage(MainActivity a,LinearLayout card,String code,List<Pin> rows,int start,CabinetGuard origin) {
        int end=Math.min(start+WiresScreen.CARD_PAGE,rows.size());
        for (int i=start;i<end;i++) {
            Pin pin=rows.get(i);
            String text=pin.label();
            ContentValues row=pin.wire();
            Long id=row.getAsLong("id");
            if (id==null || !Long.valueOf(a.cabinet).equals(row.getAsLong("cabinet_id"))) {
                card.addView(a.text(text,14,INK,false));
                continue;
            }
            String label=WiresScreen.designation(row);
            String version=CabinetGuard.fingerprint(row);
            a.item(card,text,label,()->{
                if (!origin.current(a) || !CabinetGuard.fingerprint(a.db.one("wires",id)).equals(version)) {
                    a.toast("The table has changed. Select the insert again.");
                    a.render();
                    return;
                }
                if (CabinetLinks.available(a)) CabinetLinks.openEnd(a,row,pin.side()==1);
                else WiresScreen.openContact(a,code,id);
            });
        }
        if (end<rows.size()) {
            LinearLayout next=a.col();
            card.addView(next,a.lp());
            a.btn(next,"Show more contacts · " + (rows.size()-end),()->{
                if (next.getParent()!=card) return;
                card.removeView(next);
                pinPage(a,card,code,rows,end,origin);
            },false);
        }
    }
}
