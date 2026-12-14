package org.wiringworkbench.android;

import android.content.ContentValues;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class EndpointScreen {
    private static final String[] GROUPS=ConnectionOrder.GROUP_LABELS;
    private EndpointScreen() {}

    static Map<String,EndpointIndex.Entry> index(MainActivity a) {
        a.refreshWindow();
        if (a.endpointCache==null) {
            List<ContentValues> rows=a.db.endpointRows(a.cabinet);
            a.endpointHasRows=!rows.isEmpty();
            a.noPointRows=a.noPointLeft=a.noPointNotes=0;
            for (ContentValues row:rows) if (EndpointIndex.unassigned(row)) {
                a.noPointRows++;
                if (!new ConnectionProgress(row,0).complete()) a.noPointLeft++;
                if (!Db.s(row,"field_note").trim().isEmpty()) a.noPointNotes++;
            }
            a.endpointCache=EndpointIndex.build(rows);
            Map<String,String> notes=a.db.pointNotes(a.cabinet);
            for (EndpointIndex.Entry entry:a.endpointCache.values()) {
                if (notes.containsKey(entry.key) || notes.containsKey(EndpointIndex.base(entry.key))) entry.attention=true;
            }
        }
        return a.endpointCache;
    }

    static void show(MainActivity a) {
        Map<String,EndpointIndex.Entry> entries=index(a);
        if (a.endpointGroup<0) {
            a.endpointGroup=ConnectionOrder.UD_CONNECTOR;
            for (int group : ConnectionOrder.GROUP_ORDER) {
                if (entries.values().stream().anyMatch(e->e.group==group)) {
                    a.endpointGroup=group;
                    break;
                }
            }
        }
        a.title(a.content,"Wiring");
        a.btn(a.content,"Choose panel",a::factoryCatalog,!a.endpointHasRows);
        LinearLayout buttons=a.col(), results=a.col();
        List<Button> groups=new ArrayList<>();
        Runnable refresh=()->{
            boolean searching=!a.endpointSearch.trim().isEmpty();
            buttons.setVisibility(a.endpointOnlyNotes?android.view.View.GONE:android.view.View.VISIBLE);
            for(int i=0;i<groups.size();i++) {
                Button b=groups.get(i);
                boolean active=!searching && a.endpointGroup==ConnectionOrder.GROUP_ORDER[i];
                b.setSelected(active);
                b.setTextColor(Theme.INK);
                b.setBackground(a.press(a.outlined(active?Theme.ELEVATED:Theme.SURFACE,Theme.LINE,12),12));
            }
            fill(a,results,entries);
        };
        EditText search=WiresScreen.searchField(a,"Connector, terminal block, or equipment",a.endpointSearch,
                value->{a.endpointSearch=value;a.endpointLimit=MainActivity.PAGE;},refresh);
        a.space(a.content,8);
        a.content.addView(search,a.lp());
        a.item(a.content,"Search conductors","",()->a.openConnections(""));
        a.space(a.content,8);
        int columns=a.textWidth()>=600?4:2;
        for(int i=0;i<GROUPS.length;i+=columns) {
            LinearLayout line=a.row();
            LinearLayout.LayoutParams lineParams=a.lp();
            if(i>0) lineParams.topMargin=a.dp(4);
            buttons.addView(line,lineParams);
            for(int j=0;j<columns;j++) {
                int group=ConnectionOrder.GROUP_ORDER[i+j];
                Button button=a.button(GROUPS[group],()->{
                    a.endpointGroup=group; a.endpointLimit=MainActivity.PAGE;
                    if (!a.endpointSearch.isEmpty()) search.setText("");
                    else refresh.run();
                },false);
                button.setTextSize(a.textWidth()<260?13:14);
                if (a.textWidth()<210 && group!=ConnectionOrder.EQUIPMENT) {
                    button.setContentDescription(GROUPS[group]);
                    button.setText(GROUPS[group].substring(GROUPS[group].indexOf(' ')+1));
                }
                button.setPadding(a.dp(3),a.dp(4),a.dp(3),a.dp(4));
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
                if(j>0) params.leftMargin=a.dp(4);
                line.addView(button,params);
                groups.add(button);
            }
        }
        a.content.addView(buttons,a.lp());
        if (a.endpointHasRows) {
            LinearLayout filters=a.col();
            a.content.addView(filters,a.lp());
            showFilter(a,filters,refresh);
        }
        a.content.addView(results,a.lp());
        refresh.run();
        if(!a.endpointHasRows) a.btn(a.content,"Import a table",a::importTable,false);
    }

    // Keep every option in sight, including with larger type and in glove mode.
    static LinearLayout filters(MainActivity a,boolean open,boolean notes,java.util.function.Consumer<String> pick) {
        LinearLayout box=a.col(),line=a.row();
        box.addView(line,a.lp());
        String current=notes?"notes":open?"left":"all";
        String[][] options={{"all","All"},{"left","Remaining"},{"notes","Notes"}};
        float[] weights={0.78f,1.08f,1.34f};
        for (int i=0;i<options.length;i++) {
            if (i==2 && a.textWidth()<300) {
                a.space(box,4);
                line=a.row();
                box.addView(line,a.lp());
            }
            String key=options[i][0];
            boolean active=key.equals(current);
            Button button=a.button(options[i][1],()->pick.accept(key),false);
            button.setSelected(active);
            button.setTextSize(14);
            button.setPadding(a.dp(3),a.dp(5),a.dp(3),a.dp(5));
            button.setTextColor(active?Theme.ON_STEEL:Theme.SUB);
            button.setBackground(a.press(active?a.shape(Theme.STEEL,16):a.outlined(Theme.SURFACE,Theme.LINE,16),16));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,weights[i]);
            if (line.getChildCount()>0) lp.leftMargin=a.dp(4);
            line.addView(button,lp);
        }
        return box;
    }

    private static void showFilter(MainActivity a,LinearLayout box,Runnable refresh) {
        box.removeAllViews();
        box.addView(filters(a,a.endpointOnlyOpen,a.endpointOnlyNotes,choice->{
            a.endpointOnlyOpen="left".equals(choice);
            a.endpointOnlyNotes="notes".equals(choice);
            a.endpointLimit=MainActivity.PAGE;
            showFilter(a,box,refresh);
            refresh.run();
        }),a.lp());
    }

    private static void fill(MainActivity a,LinearLayout results,Map<String,EndpointIndex.Entry> entries) {
        results.removeAllViews();
        String query=Wiring.upper(a.endpointSearch);
        if (query.startsWith("-") || query.startsWith("+") || query.startsWith("=")) query=Wiring.normPos(query);
        List<EndpointIndex.Entry> matches=new ArrayList<>();
        for(EndpointIndex.Entry e:entries.values()) {
            if (a.endpointOnlyOpen && e.complete() || a.endpointOnlyNotes && !e.attention) continue;
            if (query.isEmpty()?a.endpointOnlyNotes || e.group==a.endpointGroup:
                    Wiring.upper(e.key).contains(query) || Wiring.upper(e.label).contains(query)) matches.add(e);
        }
        int unassigned=a.endpointOnlyNotes?a.noPointNotes:a.endpointOnlyOpen?a.noPointLeft:a.noPointRows;
        if (unassigned>0 && query.isEmpty()) {
            a.btn(results,"Unassigned · "+unassigned,()->a.openConnections("",true),false);
            if (entries.isEmpty() || matches.isEmpty() && a.endpointOnlyNotes) return;
        }
        String caption=a.endpointOnlyNotes?"Locations with notes":query.isEmpty()?GROUPS[a.endpointGroup]:"Search results";
        a.caption(results,caption+" · "+matches.size());
        if(matches.isEmpty()) {
            a.label(results,!a.endpointHasRows?"Choose a panel or import your own table.":
                    a.endpointOnlyOpen?"No remaining operations match this filter.":
                    a.endpointOnlyNotes?"No locations with notes match this filter.":
                    query.isEmpty()?"There are no items of this type in the table.":"No matches found.");
            return;
        }
        boolean twoColumns=a.textWidth()>=580;
        int visible=Math.min(matches.size(),a.endpointLimit);
        for(int i=0;i<visible;) {
            LinearLayout row=a.row(); row.setGravity(Gravity.TOP); results.addView(row,a.lp());
            for(int column=0;column<(twoColumns?2:1);column++) {
                LinearLayout cell=a.col();
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
                if(column==1)p.leftMargin=a.dp(8);
                row.addView(cell,p);
                if(i<visible) {
                    EndpointIndex.Entry entry=matches.get(i++);
                    String status="Connected "+entry.connected+" of "+entry.contacts;
                    if (entry.unknownOperations>0) status+=" · Operations to review: "+entry.unknownOperations;
                    if (entry.pendingFinishes>0) status+=" · Ends still to mark: "+entry.pendingFinishes;
                    Button item=a.item(cell,entry.label,status+(entry.attention?" · Needs attention":""),()->a.openConnections(entry.key));
                    if (entry.complete() || entry.attention) {
                        SpannableString text=new SpannableString(item.getText());
                        int start=entry.label.length()+1, end=start+status.length();
                        if (entry.complete()) text.setSpan(new ForegroundColorSpan(Theme.OK),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        if (entry.attention) text.setSpan(new ForegroundColorSpan(Theme.WARN),end,text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        item.setText(text);
                    }
                }
            }
        }
        if(visible<matches.size()) a.btn(results,"Show more",()->{a.endpointLimit+=MainActivity.PAGE;fill(a,results,entries);},false);
    }
}
