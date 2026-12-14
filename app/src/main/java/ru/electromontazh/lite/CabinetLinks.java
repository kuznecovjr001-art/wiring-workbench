package ru.electromontazh.lite;

import android.content.ContentValues;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static ru.electromontazh.lite.Db.s;
import static ru.electromontazh.lite.MainActivity.*;

/** Table relationships for cabinets without CAD. All labels, endpoints and marks come from the open revision. */
final class CabinetLinks {
    static final String CONTACT="linkContact";
    private static final String NONE="@none", LOOP="@loop";
    private static final int PAGE=30;
    private static final String[][] FILTERS={{"all","All"},{"left","Remaining"},{"notes","Notes"}};

    static final class State {
        String scope="", point="", peer="", contact="", query="", filter="all";
        boolean placement;
        int limit=PAGE;
        void bind(ContentValues cabinet) {
            String id=Db.id(cabinet)+"|"+s(cabinet,"instance_uuid")+"|"+s(cabinet,"type_code")
                    +"|"+s(cabinet,"variant_code")+"|"+s(cabinet,"revision_code")+"|"+s(cabinet,"package_sha256");
            if (!scope.equals(id)) {
                scope=id;
                point=peer=query=contact="";
                filter="all";
                limit=PAGE;
                placement=false;
            }
        }
        void save(Bundle b) {
            b.putString("links.scope",scope);
            b.putString("links.point",point);
            b.putString("links.contact",contact);
            b.putString("links.peer",peer);
            b.putString("links.query",query);
            b.putString("links.filter",filter);
            b.putBoolean("links.placement",placement);
            b.putInt("links.limit",limit);
        }
        void restore(Bundle b) {
            scope=b.getString("links.scope","");
            point=b.getString("links.point","");
            contact=b.getString("links.contact",point);
            peer=b.getString("links.peer","");
            query=b.getString("links.query","");
            filter=b.getString("links.filter","all");
            placement=b.getBoolean("links.placement");
            limit=Math.max(PAGE,b.getInt("links.limit",PAGE));
        }
        boolean back(MainActivity a) {
            if (placement) placement=false;
            else if (!peer.isEmpty()) peer="";
            else if (!point.isEmpty()) point="";
            else return false;
            a.render();
            return true;
        }
    }

    private static final class End {
        final String key,label,device;
        End(ContentValues w,String side) {
            String raw=s(w,side+"_point");
            device=Wiring.isRealPoint(raw) ? Wiring.normPos(raw) : "";
            String place=s(w,side+"_place").trim();
            // The boundary stays unambiguous when equipment codes and terminals contain separators.
            key=device.isEmpty() ? NONE : device.length()+":"+device+Wiring.upper(place);
            label=device.isEmpty() ? "Without specified instrument" : device+(place.isEmpty()?"":" · "+place);
        }
    }

    static final class Group {
        final String key,label;
        int left,total,notes,rows;
        Group(String key,String label) { this.key=key; this.label=label; }
        void add(Link link) {
            rows++;
            left+=link.left;
            total+=link.total;
            if (link.note) notes++;
        }
        String status() {
            String progress=left>0 ? "Remaining "+left+" of "+total
                    : total>0 ? "All marked · "+total : "Check against the source";
            return progress+(notes==0?"":"\nWith comments · "+notes);
        }
    }

    static final class Link {
        final ContentValues wire;
        final End here;
        final String peer,other;
        final int ends,total,left;
        final boolean note;
        Link(ContentValues wire,End here,End there,int ends) {
            this.wire=wire;
            this.here=here;
            this.ends=ends;
            peer=ends==3 ? LOOP : there.key;
            other=ends==3 ? "Inside one place" : NONE.equals(there.key) ? "No response" : "↔ "+there.label;
            total=Db.requiredAt(wire,ends);
            left=Db.remainingAt(wire,ends);
            note=!s(wire,"field_note").trim().isEmpty();
        }
    }

    static List<Link> index(List<ContentValues> wires) {
        List<Link> out=new ArrayList<>(wires.size()*2);
        for (ContentValues w:wires) {
            End a=new End(w,"from"), b=new End(w,"to");
            if (a.key.equals(b.key)) {
                // Both terminals here count on a jumper. A reserve with no assigned end is a single separate row.
                out.add(new Link(w,a,b,NONE.equals(a.key)?4:3));
            } else {
                if (!NONE.equals(a.key)) out.add(new Link(w,a,b,1));
                if (!NONE.equals(b.key)) out.add(new Link(w,b,a,2));
            }
        }
        return out;
    }

    static boolean available(MainActivity a) {
        return a.cabinet>=0 && a.db.typeCode(a.cabinet).startsWith("FACTORY-") && TypeModel.of(a.db,a.cabinet)==null;
    }

    static void render(MainActivity a) {
        State state=a.links;
        List<Link> links=index(a.db.wires(a.cabinet));
        Map<String,String> labels=new LinkedHashMap<>();
        for (Link link:links) labels.putIfAbsent(link.here.key,link.here.label);
        if (!labels.containsKey(state.point)) state.point=state.peer="";
        a.title(a.content,"Table linkages");
        if (state.point.isEmpty()) {
            a.label(a.content,"Select the instrument, then the second end of the connection. Addresses are taken from the table. Check them on the document.");
        } else {
            a.btn(a.content,state.peer.isEmpty() ? "‹ All equipment" : "‹ Connections "+labels.get(state.point),()->state.back(a),false);
            if (state.peer.isEmpty()) a.caption(a.content,labels.get(state.point));
            else for (Link link:links) if (link.here.key.equals(state.point) && link.peer.equals(state.peer)) {
                a.caption(a.content,link.here.label+"  "+link.other);
                break;
            }
        }
        a.space(a.content,8);
        LinearLayout rows=a.col();
        Runnable update=()->fill(a,state,links,rows);
        a.content.addView(WiresScreen.searchField(a,"Instrument, conductor, contact or comment",state.query,
                q->{state.query=q; state.limit=PAGE;},update),a.lp());
        a.space(a.content,6);
        a.content.addView(a.chips(FILTERS,state.filter,k->{state.filter=k;state.limit=PAGE;a.render();}));
        if (state.point.isEmpty()) {
            Button placement=a.button("Accommodation",()->{state.placement=true;a.render();},false);
            placement.setContentDescription("Position · Conditional diagram");
            boolean stack=a.bodyWidth()<365*a.getResources().getConfiguration().fontScale;
            LinearLayout top=stack ? a.col() : a.row();
            top.addView(a.text("Position of the instruments on the conditional scheme",13,SUB,false),stack ? a.lp() : a.weight());
            if (stack) top.addView(placement,a.lp()); else top.addView(placement);
            a.space(a.content,6);
            a.content.addView(top,a.lp());
        }
        a.content.addView(rows,a.lp());
        update.run();
    }

    private static void fill(MainActivity a,State s,List<Link> links,LinearLayout rows) {
        rows.removeAllViews();
        boolean devices=s.point.isEmpty();
        boolean pairs=!devices && s.peer.isEmpty();
        Map<String,Group> groups=new LinkedHashMap<>();
        List<Link> contacts=new ArrayList<>();
        String query=s.query.trim();
        String normalized=address(query);
        boolean addressMatch=!normalized.isEmpty() && links.stream().anyMatch(link->
                (devices || link.here.key.equals(s.point)) && address(link.here.label).contains(normalized));
        for (Link link:links) {
            if (!devices && !s.point.equals(link.here.key)) continue;
            if (devices && link.ends!=4 && (FieldRecords.addressEnds(link.wire,query)&link.ends)==0) continue;
            if (!s.peer.isEmpty() && !s.peer.equals(link.peer)) continue;
            if ("left".equals(s.filter) && link.left==0 || "notes".equals(s.filter) && !link.note) continue;
            if (!query.isEmpty() && !(addressMatch ? address(link.here.label).contains(normalized)
                    : !devices && !normalized.isEmpty() && address(link.other).contains(normalized)
                            || WiresScreen.searchMatches(link.wire,query))) continue;
            if (devices || pairs) {
                String key=devices ? link.here.key : link.peer;
                String label=devices ? link.here.label : link.other;
                groups.computeIfAbsent(key,id->new Group(id,label)).add(link);
            } else contacts.add(link);
        }
        List<Group> items=new ArrayList<>(groups.values());
        items.sort((x,y)->Wiring.natCompare(x.label,y.label));
        int count=devices || pairs ? items.size() : contacts.size();
        if (count==0) {
            a.label(rows,"No strings on this filter.");
            if (!query.isEmpty() || !"all".equals(s.filter))
                a.btn(rows,"Disable Search and Filter",()->{s.query="";s.filter="all";a.render();},false);
            return;
        }
        a.caption(rows,(devices ? "Apparatus and locations" : pairs ? "Connections" : "Table lines")+" · "+count);
        int columns=Math.max(1,Math.min(3,(int)((a.bodyWidth()-40)/((devices||pairs?304:405)*a.getResources().getConfiguration().fontScale))));
        if (a.landscapeTabs()) columns=1;
        LinearLayout line=null;
        for (int i=0;i<Math.min(s.limit,count);i++) {
            if (i%columns==0) {
                line=a.row();
                line.setGravity(Gravity.TOP);
                line.setWeightSum(columns);
                rows.addView(line,a.lp());
            }
            Button button;
            if (devices || pairs) {
                Group group=items.get(i);
                button=card(a,group.label,group.status(),()->{
                    if (devices) s.point=group.key; else s.peer=group.key;
                    a.render();
                });
            } else {
                Link link=contacts.get(i);
                ContentValues w=link.wire;
                String designation=WiresScreen.designation(w);
                String route="A   "+WiresScreen.endText(w,true)+"\nB   "+WiresScreen.endText(w,false);
                String status=link.left>0?"Staying here · "+link.left:link.total>0?"It's all marked.":"Check against the source";
                if (link.ends==4) route=FieldRecords.sourceLabel(w)+"\n"+route;
                if (link.note) status+="\nNote · "+Db.s(w,"field_note");
                if (!"ok".equals(Db.s(w,"verify")) && link.total>0) status+="\nCheck against the source";
                button=card(a,designation.isEmpty()?"No marking":"Conductor "+designation,route+"\n"+status,()->{
                    open(a,w,link.here.key);
                });
            }
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            lp.setMargins(a.dp(3),a.dp(4),a.dp(3),a.dp(4));
            line.addView(button,lp);
        }
        if (count>s.limit) a.btn(rows,"Show another "+Math.min(PAGE,count-s.limit),()->{s.limit+=PAGE;fill(a,s,links,rows);},false);
    }

    static void openEnd(MainActivity a,ContentValues wire,boolean from) {
        open(a,wire,new End(wire,from?"from":"to").key);
    }

    private static void open(MainActivity a,ContentValues wire,String key) {
        a.remember();
        a.links.bind(a.db.one("cabinets",a.cabinet));
        a.links.contact=key;
        a.highlightWire=Db.id(wire);
        a.highlightPending=true;
        a.wireShow=WiresScreen.CARD_PAGE;
        a.pinSearch=null; a.otherFilter="";
        a.nodeWireFilter="all";
        a.page=CONTACT;
        a.render();
    }

    // A designation can occur at two locations even on the same wire. Retain the actual side mask.
    static void contact(MainActivity a) {
        List<ContentValues> wires=new ArrayList<>();
        Map<Long,Integer> ends=new LinkedHashMap<>();
        End point=null;
        if (available(a)) for (Link link:index(a.db.wires(a.cabinet))) {
            if (!link.here.key.equals(a.links.contact)) continue;
            point=link.here;
            wires.add(link.wire);
            ends.put(Db.id(link.wire),link.ends);
        }
        if (point==null) {
            a.label(a.content,"No location found in the open table. Select the instrument again.");
            a.btn(a.content,"To the linkage scheme",()->a.openTab("map"),false);
            return;
        }
        a.title(a.content,point.label);
        WiresScreen.renderNodeWires(a,wires,ends,java.util.Collections.singletonList(point.device));
    }

    private static String address(String text) {
        String value=Wiring.upper(text).replace("·","").replace(" ","");
        return value.startsWith("-") ? value.substring(1) : value;
    }

    private static Button card(MainActivity a,String heading,String message,Runnable click) {
        Button b=a.button("",click,false);
        SpannableString text=new SpannableString(heading+"  ›\n"+message);
        text.setSpan(new StyleSpan(android.graphics.Typeface.BOLD),0,heading.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.RelativeSizeSpan(1.13f),0,heading.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setText(text);
        b.setTypeface(Theme.medium);
        b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        b.setPadding(a.dp(14),a.dp(11),a.dp(10),a.dp(11));
        b.setBackground(a.press(a.outlined(CARD,Theme.LINE,12),12));
        b.setMinHeight(a.dp(64));
        return b;
    }

    private CabinetLinks() {}
}
