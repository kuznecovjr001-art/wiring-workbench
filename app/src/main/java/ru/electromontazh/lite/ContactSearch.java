package ru.electromontazh.lite;

import android.content.ContentValues;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Search within one pin list. A leading colon means an exact, case-sensitive pin on this side. */
final class ContactSearch {
    private ContactSearch() {}

    /** A jumper may start and finish in the same connector. An exact pin selects only its matching side. */
    static int matchingEnds(ContentValues wire,int ends,String query) {
        if (query.isEmpty()) return ends;
        if (!query.startsWith(":")) return WiresScreen.searchMatches(wire,query)?ends:0;
        String pin=query.substring(1).trim();
        if (pin.isEmpty()) return 0;
        int local=0;
        if (pin.equals(Db.s(wire,"from_pin").trim())) local|=1;
        if (pin.equals(Db.s(wire,"to_pin").trim())) local|=2;
        return ends & local;
    }

    /** A different orientation invalidates the old pixel offset. Keep a single result in reach on return. */
    static void restore(MainActivity a,android.widget.ScrollView scroll,int y) {
        if (a.scroller!=scroll || a.isDestroyed()) return;
        View result=scroll.findViewWithTag("single-pin-result");
        if (result==null) { scroll.scrollTo(0,y); return; }
        android.graphics.Rect bounds=new android.graphics.Rect();
        result.getDrawingRect(bounds);
        scroll.offsetDescendantRectToMyCoords(result,bounds);
        int height=scroll.getHeight();
        if (y>bounds.top || y+height<bounds.bottom) {
            int room=Math.max(0,height-bounds.height());
            y=Math.max(0,bounds.top-Math.min(room,a.dp(36)));
        }
        scroll.scrollTo(0,y);
    }

    static void bind(MainActivity a,LinearLayout modes,Button print,List<ContentValues> all,
                     Map<Long,Integer> ends,List<String> prefixes) {
        List<ContentValues> visible=new ArrayList<>();
        Map<Long,Integer> selected=new java.util.HashMap<>();
        LinearLayout search=a.row();
        LinearLayout results=a.col();
        TextView count=a.text("",14,MainActivity.SUB,true);
        a.content.addView(search,a.lp());
        a.content.addView(count,a.lp());
        a.content.addView(results,a.lp());
        CabinetGuard target=new CabinetGuard(a);
        print.setOnClickListener(v->{
            if (v.isEnabled() && target.current(a)) PrintScreen.selectFor(a,visible,selected);
        });

        Runnable fill=()->{
            String query=a.pinSearch==null?"":a.pinSearch.trim();
            visible.clear();
            selected.clear();
            for (ContentValues wire:all) {
                long id=Db.id(wire);
                int local=matchingEnds(wire,ends.get(id),query);
                if (local!=0) { visible.add(wire); selected.put(id,local); }
            }
            results.setTag(!query.isEmpty() && visible.size()==1?"single-pin-result":null);
            count.setVisibility(a.pinSearch==null?View.GONE:View.VISIBLE);
            count.setText(query.isEmpty()?"For a precise search, enter here : and contact, e.g. :a1"
                    :"Found "+visible.size()+" of "+all.size());
            print.setEnabled(!PrintScreen.printableEnds(visible,selected).isEmpty());
            if (!query.isEmpty() && visible.isEmpty()) {
                results.removeAllViews();
                a.label(results,"Nothing found. Check the address and list filters.");
            } else WiresScreen.fillNodeWireList(a,results,visible,selected,prefixes);
        };
        if (all.isEmpty() && a.pinSearch==null) { fill.run(); return; }
        EditText field=WiresScreen.searchField(a,"Contact, address or guide",a.pinSearch==null?"":a.pinSearch,value->{
            a.pinSearch=value;
            a.contactVersion++;
            a.highlightPending=false;
            print.setEnabled(false);
            results.removeAllViews();
            count.setText("Search…");
        },fill);
        field.setContentDescription("Search this contact list");
        search.addView(field,a.weight());
        InputMethodManager keyboard=a.getSystemService(InputMethodManager.class);
        ImageButton find=a.icon(R.drawable.ic_search,"Find a contact in this list",v->{
            v.setVisibility(View.GONE);
            a.pinSearch="";
            search.setVisibility(View.VISIBLE);
            count.setVisibility(View.VISIBLE);
            field.requestFocus();
            field.post(()->{ if (field.hasFocus() && keyboard!=null) keyboard.showSoftInput(field,0); });
        });
        int touch=a.dp(MoreScreen.gloves(a)?56:48);
        LinearLayout.LayoutParams icon=new LinearLayout.LayoutParams(touch,touch);
        icon.leftMargin=a.dp(6);
        modes.addView(find,icon);
        Button close=a.button("×",()->{
            if (keyboard!=null) keyboard.hideSoftInputFromWindow(field.getWindowToken(),0);
            field.clearFocus();
            field.setText("");
            if (a.pendingSearch!=null) a.handler.removeCallbacks(a.pendingSearch);
            a.pinSearch=null;
            search.setVisibility(View.GONE);
            find.setVisibility(View.VISIBLE);
            fill.run();
        },false);
        close.setContentDescription("Close search and show all contacts");
        close.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,24);
        close.setPadding(0,0,0,0);
        search.addView(close,new LinearLayout.LayoutParams(icon));
        find.setVisibility(a.pinSearch==null?View.VISIBLE:View.GONE);
        search.setVisibility(a.pinSearch==null?View.GONE:View.VISIBLE);
        fill.run();
    }
}
