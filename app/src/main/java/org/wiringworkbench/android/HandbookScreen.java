package org.wiringworkbench.android;

import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class HandbookScreen {
    private HandbookScreen() {}

    private static JSONArray documents(MainActivity a) throws IOException, JSONException {
        try (BufferedReader reader=new BufferedReader(new InputStreamReader(
                a.getAssets().open("handbook/index.json"), StandardCharsets.UTF_8))) {
            StringBuilder json=new StringBuilder();
            String line;
            while ((line=reader.readLine())!=null) json.append(line);
            return new JSONArray(json.toString());
        }
    }

    static void index(MainActivity a) {
        a.title(a.content,"Connector reference");
        a.label(a.content,"Choose a topic from the reference.");
        try {
            JSONArray docs=documents(a);
            String group="";
            for (int i=0;i<docs.length();i++) {
                JSONObject doc=docs.getJSONObject(i);
                if (!group.equals(doc.getString("group"))) {
                    group=doc.getString("group");
                    a.caption(a.content,group);
                }
                String id=doc.getString("id");
                a.item(a.content,doc.getString("title"),doc.getString("detail"),()->open(a,id));
            }
        } catch (IOException | JSONException e) { unavailable(a); }
    }

    private static void open(MainActivity a,String id) {
        open(a,id,0);
    }

    private static void open(MainActivity a,String id,int page) {
        a.manualId=id;
        a.manualPage=page;
        a.push("manual");
    }

    static void manual(MainActivity a) {
        try {
            JSONArray docs=documents(a);
            for (int i=0;i<docs.length();i++) {
                JSONObject doc=docs.getJSONObject(i);
                if (doc.getString("id").equals(a.manualId)) {
                    reader(a,doc);
                    return;
                }
            }
        } catch (IOException | JSONException e) { /* Show the same recovery path for a missing sheet. */ }
        unavailable(a);
    }

    private static void unavailable(MainActivity a) {
        a.label(a.content,"Could not open the bundled reference pages. Reinstall Wiring Workbench.");
    }

    private static void reader(MainActivity a,JSONObject doc) throws JSONException {
        JSONArray pages=doc.getJSONArray("pages");
        String[] paths=new String[pages.length()];
        List<String> labels=new ArrayList<>();
        for (int i=0;i<pages.length();i++) {
            int page=pages.getInt(i);
            paths[i]="file:///android_asset/handbook/"+doc.getString("id")+"/"+page+".html";
            labels.add("Page "+page+" of the guide");
        }
        a.manualPage=Math.max(0,Math.min(a.manualPage,pages.length()-1));
        a.root.removeAllViews();
        LinearLayout bar=a.col();
        bar.setPadding(a.dp(12),a.dp(8),a.dp(12),a.dp(4));
        bar.addView(a.text(doc.getString("group")+" · "+doc.getString("title"),16,Theme.INK,true));
        a.root.addView(bar,a.lp());
        WebView web=new WebView(a);
        a.manualView=web;
        WebSettings options=web.getSettings();
        options.setAllowFileAccess(false);
        options.setAllowContentAccess(false);
        options.setBlockNetworkLoads(true);
        options.setBuiltInZoomControls(true);
        options.setDisplayZoomControls(false);
        options.setUseWideViewPort(true);
        options.setLoadWithOverviewMode(true);
        a.root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout controls=a.row();
        controls.setPadding(a.dp(8),a.dp(4),a.dp(8),a.dp(4));
        a.root.addView(controls,a.lp());
        Button back=a.button("‹",()->{},false);
        Button select=a.button("",()->{},false);
        Button next=a.button("›",()->{},false);
        back.setContentDescription("Previous page");
        next.setContentDescription("Next page");
        controls.addView(back,new LinearLayout.LayoutParams(a.dp(52),-2));
        controls.addView(select,a.weight());
        controls.addView(next,new LinearLayout.LayoutParams(a.dp(52),-2));
        Runnable refresh=()->{
            web.loadUrl(paths[a.manualPage]);
            select.setText("Page "+(a.manualPage+1)+" of "+paths.length);
            select.setContentDescription(select.getText()+". "+labels.get(a.manualPage)+". Choose a page");
            select.setEnabled(paths.length>1);
            back.setEnabled(a.manualPage>0);
            next.setEnabled(a.manualPage+1<paths.length);
            back.setAlpha(back.isEnabled()?1f:0.4f);
            next.setAlpha(next.isEnabled()?1f:0.4f);
        };
        List<Runnable> jumps=new ArrayList<>();
        for (int i=0;i<paths.length;i++) {
            int page=i;
            jumps.add(()->{a.manualPage=page;refresh.run();});
        }
        back.setOnClickListener(v->{a.manualPage--;refresh.run();});
        next.setOnClickListener(v->{a.manualPage++;refresh.run();});
        select.setOnClickListener(v->a.choose("Go to a reference page",labels,jumps));
        refresh.run();
    }
}
