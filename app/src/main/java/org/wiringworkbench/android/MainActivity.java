package org.wiringworkbench.android;


import android.app.*;
import android.content.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public final class MainActivity extends FitterActivity {
    static final boolean WIRING_ONLY=true;
    static final int CONNECTION_PAGE=24;
    static final int EXPORT_PRINT=29, EXPORT_USB=30, IMPORT_TABLE=41, EXPORT_HTML=42, EXPORT_FIELD=45, EXPORT_WORK=46, PAGE=64;
    final Handler handler=new Handler(Looper.getMainLooper());
    Runnable pendingSearch;
    final Set<String> printSelection=new LinkedHashSet<>();
    final Set<Long> expandedConnections=new HashSet<>();
    int wireShow=CONNECTION_PAGE, endpointGroup=-1, endpointLimit=PAGE;
    String endpointSearch="";
    Map<String,EndpointIndex.Entry> endpointCache;
    private long seenVersion=-1;
    private LinearLayout undoBar;
    private AlertDialog removePrompt;
    private final MarkAction.Touch markTouch=new MarkAction.Touch();
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        markTouch.observe(event);
        return super.dispatchTouchEvent(event);
    }
    void wireRecordSaved() {
        db.recordsChanged();
        seenVersion=db.dataVersion();
        endpointCache=null;
    }

    boolean refreshWindow() {
        long version=db.dataVersion();
        boolean stale=seenVersion>=0 && version!=seenVersion;
        if (stale) endpointCache=null;
        seenVersion=version;
        return stale;
    }
    boolean endpointHasRows, endpointOnlyOpen, endpointOnlyNotes, onlyNotes;
    boolean unassigned;
    int noPointRows, noPointLeft, noPointNotes;
    ConnectionOrder connectionOrder=ConnectionOrder.TABLE, searchOrder=ConnectionOrder.TABLE;
    private ScrollView scroller;
    private final Map<String,Integer> scrollMemory=new HashMap<>();
    String manualId="";
    int manualPage;
    android.webkit.WebView manualView;
    String page="wires", location="", wireSearch="", printSearch="", usbProbe="";
    boolean usbShowSerial, onlyOpen;
    long cabinet, printJob;
    final PrintForm printForm=new PrintForm();
    final PendingExports exports=new PendingExports();
    FieldRecords.Draft fieldDraft;
    LinearLayout root, content;
    Db db;
    private final ArrayDeque<String> history=new ArrayDeque<>();

    @Override protected void attachBaseContext(android.content.Context base) {
        if (!Theme.prefs(base).getBoolean("large", false)) { super.attachBaseContext(base); return; }
        android.content.res.Configuration config = new android.content.res.Configuration(base.getResources().getConfiguration());
        float scale=Math.max(1f,Math.min(1.15f,config.screenWidthDp/340f));
        config.densityDpi = Math.round(config.densityDpi * scale);
        config.screenWidthDp=Math.round(config.screenWidthDp/scale);
        config.screenHeightDp=Math.round(config.screenHeightDp/scale);
        config.fontScale *= 1.1f;
        super.attachBaseContext(base.createConfigurationContext(config));
    }

    @Override protected void onCreate(Bundle state) {
        Theme.apply(this); setTheme(Theme.dark?R.style.AppTheme:R.style.AppThemeLight); Theme.fonts(this); syncColors();
        super.onCreate(state);
        if (MoreScreen.keepScreen(this)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        db=new Db(getApplicationContext());
        cabinet=Theme.prefs(this).getLong("table",1);
        connectionOrder=ConnectionOrder.stored(Theme.prefs(this).getString("connectionOrder",""),ConnectionOrder.TABLE);
        searchOrder=ConnectionOrder.stored(Theme.prefs(this).getString("searchOrder",""),ConnectionOrder.TABLE);
        // Each task restores its own table even when another window has changed the launch preference.
        long savedCabinet=state==null?cabinet:state.getLong("cabinet",cabinet);
        if (db.one("cabinets",savedCabinet)==null) {
            cabinet=1;
            state=null;
        } else cabinet=savedCabinet;
        if (state!=null) {
            exports.restore(state);
            printForm.load(state);
            wireShow=state.getInt("wireShow",CONNECTION_PAGE);
            String key=state.getString("scrollKey");
            if (key!=null) scrollMemory.put(key,state.getInt("scrollY"));
            endpointGroup=state.getInt("endpointGroup",-1); endpointSearch=state.getString("endpointSearch","");
            endpointLimit=state.getInt("endpointLimit",PAGE);
            endpointOnlyOpen=state.getBoolean("endpointOnlyOpen");
            unassigned=state.getBoolean("unassigned");
            endpointOnlyNotes=state.getBoolean("endpointOnlyNotes");
            onlyNotes=state.getBoolean("onlyNotes");
            manualId=state.getString("manualId",""); manualPage=state.getInt("manualPage");
            page=state.getString("page","wires"); printJob=state.getLong("job");
            printSearch=state.getString("printSearch",""); wireSearch=state.getString("wireSearch",""); onlyOpen=state.getBoolean("open"); location=state.getString("location","");
            List<String> selection=state.getStringArrayList("selection"), paths=state.getStringArrayList("history");
            if (selection!=null) printSelection.addAll(selection);
            if (paths!=null) history.addAll(paths);
            long[] expanded=state.getLongArray("expandedConnections");
            if (expanded!=null) for (long id:expanded) expandedConnections.add(id);
        }
        Bundle editorState=state;
        if (getLastNonConfigurationInstance() instanceof FileSession previous) {
            files=previous;
            if (files.draft!=null) {
                editorState=new Bundle();
                editorState.putBundle("workingRecord",files.draft);
                files.draft=null;
            }
        }
        render();
        FieldRecords.restore(this,editorState,()->{wireRecordSaved();render();},this::editPoint,this::manual);
        if (state!=null && state.containsKey("newNumber") && fieldDraft==null)
            newCabinet(files.number==null?state.getString("newNumber",""):files.number);
        files.number=null;
        if (state!=null)
            MarkerEditor.restore(this,files.marker!=null?files.marker:state.getBundle("markerEditor"));
        files.marker=null;
    }
    @Override public Object onRetainNonConfigurationInstance() {
        retainingFiles=true;
        files.draft=FieldRecords.snapshot(this);
        files.marker=markerEditor==null?null:markerEditor.snapshot();
        files.number=numberPrompt!=null && numberPrompt.isShowing()?numberInput.getText().toString():null;
        files.detach(this,false);
        return files;
    }
    @Override protected void onSaveInstanceState(Bundle s) {
        FieldRecords.retain(this,s);
        printForm.save(s);
        if (markerEditor!=null) {
            Bundle draft=markerEditor.snapshot();
            if (draft!=null && draft.getString("text","").length()<=4096) s.putBundle("markerEditor",draft);
        }
        super.onSaveInstanceState(s); s.putString("page",page); s.putLong("job",printJob);
        exports.save(s);
        s.putLong("cabinet",cabinet);
        if (numberPrompt!=null && numberPrompt.isShowing())
            s.putString("newNumber",numberInput.length()<=4096?numberInput.getText().toString():"");
        s.putInt("wireShow",wireShow);
        if (scroller!=null) {
            s.putString("scrollKey",(String)scroller.getTag());
            s.putInt("scrollY",scroller.getScrollY());
        }
        s.putInt("endpointGroup",endpointGroup); s.putString("endpointSearch",endpointSearch); s.putInt("endpointLimit",endpointLimit);
        s.putBoolean("endpointOnlyOpen",endpointOnlyOpen);
        s.putBoolean("unassigned",unassigned);
        s.putBoolean("endpointOnlyNotes",endpointOnlyNotes);
        s.putBoolean("onlyNotes",onlyNotes);
        s.putString("manualId",manualId); s.putInt("manualPage",manualPage);
        s.putString("printSearch",printSearch); s.putString("wireSearch",wireSearch); s.putBoolean("open",onlyOpen); s.putString("location",location);
        s.putStringArrayList("selection",new ArrayList<>(printSelection)); s.putStringArrayList("history",new ArrayList<>(history));
        s.putLongArray("expandedConnections",expandedConnections.stream().mapToLong(Long::longValue).toArray());
    }
    @Override protected void onResume() {
        super.onResume();
        if (root!=null && refreshWindow()) render();
        else if (root!=null && "printJob".equals(page)
                && java.util.Arrays.asList(Printing.SENT,Printing.UNKNOWN).contains(Db.s(db.one("print_jobs",printJob),"status"))) render();
        files.resume(this);
        showPendingTable();
    }

    @Override protected void onStop() {
        files.detach(this,false);
        super.onStop();
    }

    /** One set of outstanding file requests per task. The UI can rotate while the provider reads. */
    private static final class FileSession {
        private MainActivity active;
        private final ArrayDeque<Consumer<MainActivity>> ready=new ArrayDeque<>();
        private boolean ended;
        volatile long tableRequest;

        Bundle draft,marker;
        MarkAction undo;
        String number;
        ConnectionTable pendingTable;

        void resume(MainActivity a) {
            active=a;
            while (!ready.isEmpty() && active==a && !a.isFinishing()) ready.removeFirst().accept(a);
        }
        void detach(MainActivity a,boolean end) {
            if (active==a) active=null;
            if (end) {
                tableRequest++;
                ended=true;
                ready.clear();
                draft=null;
                pendingTable=null;
            }
        }
        void deliver(Consumer<MainActivity> result) {
            if (ended) return;
            if (active==null || active.isChangingConfigurations()) ready.addLast(result);
            else if (!active.isFinishing() && !active.isDestroyed()) result.accept(active);
        }
    }
    private FileSession files=new FileSession();
    private boolean retainingFiles;
    private int fileTasks;
    private AlertDialog tablePrompt,numberPrompt;
    private EditText numberInput;
    private boolean closing;
    @Override protected void onDestroy() {
        FieldRecords.dismiss(this);
        if (markerEditor!=null) markerEditor.close();
        if (numberPrompt!=null) numberPrompt.dismiss();
        if (tablePrompt!=null) tablePrompt.dismiss();
        if (removePrompt!=null) removePrompt.dismiss();
        files.detach(this,!retainingFiles);
        closing=true;releaseManual();handler.removeCallbacksAndMessages(null);
        if(fileTasks==0 && db!=null)db.close();
        super.onDestroy();
    }

    private void releaseManual() {
        if (manualView==null) return;
        if (manualView.getParent() instanceof ViewGroup) ((ViewGroup)manualView.getParent()).removeView(manualView);
        manualView.destroy();
        manualView=null;
    }

    void openTab(String target) {
        if (target.equals(page) && history.isEmpty() && endpointCache!=null) return;
        history.clear(); page=target; render();
    }
    void push(String target) { history.push(page); page=target; render(); }
    private void openHandbook() {
        if (page.equals("handbook")) return;
        if (history.contains("handbook")) {
            do { page=history.pop(); } while (!page.equals("handbook"));
            render();
        } else push("handbook");
    }
    @Override public void onBackPressed() {
        if (!history.isEmpty()) { page=history.pop(); render(); }
        else if (!page.equals("wires")) { openTab("wires"); }
        else super.onBackPressed();
    }
    String printFileStem() {
        String title=db.activeTitle(cabinet);
        if (title.isEmpty()) return "Wiring";
        // '/' is a valid part of a number, '~' is not. Preserve the difference between 01/А and 01_А.
        String stem=title.replaceFirst("(?i)\\.(html?|csv)$","").replace("№ ","Panel ")
                .replace('/','~').replaceAll("[^\\p{L}\\p{N}._()~ -]","_");
        if (stem.length()<=56) return stem;
        return stem.substring(0,stem.offsetByCodePoints(0,Math.min(48,stem.codePointCount(0,stem.length()))))
                +"-"+BundledAssets.sha256(title.getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0,8);
    }

    @Override void render() {
        if (!"printJob".equals(page)) printForm.begin(-1);
        if (db==null || isDestroyed()) return;
        if (scroller!=null) scrollMemory.put((String)scroller.getTag(),scroller.getScrollY());
        releaseManual();
        if (pendingSearch!=null) handler.removeCallbacks(pendingSearch);
        LinearLayout frame=col();
        frame.setBackground(backdrop()); frame.setFitsSystemWindows(true); frame.setFocusableInTouchMode(true);
        setContentView(frame);
        renderHeader(frame);
        root=col(); frame.addView(root,new LinearLayout.LayoutParams(-1,0,1));
        ScrollView sc=new ScrollView(this);
        scroller=sc;
        String scrollKey=page+"/"+cabinet+("connections".equals(page)?"/"+unassigned+"/"+location:"");
        sc.setTag(scrollKey);
        root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        int inset=dp(contentWidth()<400?10:16);
        content=col(); content.setPadding(inset,dp(shortWindow()?6:12),inset,dp(28)); sc.addView(content);
        switch(page) {
            case "print": {
                boolean hasWires=PrintCounts.hasWires(db,cabinet);
                PrintScreen.renderJobs(this,hasWires);
                btn(content,"Enter labels manually",this::manual,!hasWires);
                break;
            }
            case "printSelect": PrintScreen.renderSelect(this); break;
            case "printJob": PrintScreen.renderJob(this); break;
            case "usb": UsbScreen.render(this); break;
            case "about": aboutScreen(); break;
            case "handbook": HandbookScreen.index(this); break;


            case "manual": HandbookScreen.manual(this); break;
            case "connections": wires(); break;
            default: page="wires"; EndpointScreen.show(this);
        }
        if ("connections".equals(page)) showUndo();
        else files.undo=null;
        renderBottomNav(frame);
        Integer y=scrollMemory.get(scrollKey);
        if (y!=null && y>0) sc.post(()->sc.scrollTo(0,y));
    }

    private static final String[][] TABS={{"wires","Wiring","Wiring: connection table"},{"print","Labeling","Labeling: markers and print jobs"}};
    private static final int[] TAB_ICONS={R.drawable.ic_tab_equipment,R.drawable.ic_tab_print};

    void renderHeader(LinearLayout frame) {
        boolean narrow=contentWidth()<400;
        LinearLayout bar = row();
        bar.setPadding(dp(narrow?4:8),dp(shortWindow()?1:5),dp(narrow?4:10),dp(shortWindow()?4:8));
        bar.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                new android.graphics.drawable.ColorDrawable(Theme.HEAD), new Livery(Livery.STRIPE, Theme.ACCENT, getResources().getDisplayMetrics().density)}));
        if ((!history.isEmpty() || !"wires".equals(page))) {
            android.widget.ImageButton b = icon(R.drawable.ic_back, "Back", v -> onBackPressed());
            b.setBackground(press(shape(0, 12), 12)); b.setColorFilter(Theme.HEAD_INK);
            LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(dp(48), dp(48)); pr.rightMargin = dp(6); bar.addView(b, pr);
        } else if (!narrow) {
            android.widget.ImageView emblem = new android.widget.ImageView(this);
            emblem.setImageResource(R.drawable.ic_emblem); emblem.setColorFilter(Theme.HEAD_INK); emblem.setContentDescription("Wiring Workbench");
            LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(dp(44), dp(24)); pr.leftMargin = dp(6); pr.rightMargin = dp(12); bar.addView(emblem, pr);
        }
        LinearLayout captions = col();
        String table=db.activeTitle(cabinet);
        String title=table.isEmpty()?"Wiring":table;
        String[] parts=table.split(" · ",3);
        String line1=parts.length==3 ? parts[0]+" · "+parts[1] : title;
        String line2=parts.length==3 ? parts[2] : "";
        if (parts.length==2 && (narrow || getResources().getConfiguration().fontScale>1.3f) && !shortWindow()) {
            line1=parts[0];
            line2=parts[1];
        }
        if (narrow || getResources().getConfiguration().fontScale>1.3f || shortWindow()) {
            if (narrow && parts.length==3 && line2.startsWith("+"))
                line2=line2.replaceFirst(" · ","\n");
        }
        // Keep the entire revision accessible even for user-supplied names.
        HorizontalScrollView identity=new HorizontalScrollView(this);
        identity.setFillViewport(true);
        identity.setHorizontalScrollBarEnabled(true);
        captions.setGravity(Gravity.CENTER_VERTICAL);
        captions.setMinimumHeight(dp(48));
        captions.addView(text(line1,shortWindow()?14:16,Theme.HEAD_INK,true));
        if (!line2.isEmpty() && (!shortWindow() || parts.length==3))
            captions.addView(text(line2,shortWindow()?12:13,Theme.HEAD_INK,false));
        captions.setContentDescription(title+". About");
        captions.setTooltipText(title);
        captions.setOnClickListener(v -> {
            if (table.isEmpty()) openAbout();
            else sheet(new AlertDialog.Builder(this).setTitle("Current table").setMessage(table)
                    .setPositiveButton("About",(d,i)->openAbout()).setNegativeButton("Close",null));
        });
        identity.addView(captions);
        bar.addView(identity,weight());
        quickModes(bar);
        android.widget.ImageButton menu = icon(R.drawable.ic_more, "Menu", v -> menu()); onBand(menu);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(48), dp(48)); mp.leftMargin = dp(6); bar.addView(menu, mp);
        frame.addView(bar);
    }

    void renderBottomNav(LinearLayout frame) {
        int openIndex=-1;
        String current=page.startsWith("print") || page.equals("usb") ? "print" : "wires";
        boolean rail = rail();
        boolean shortRail=rail && shortWindow();
        LinearLayout tabs = rail ? col() : row();
        if (rail) {
            int side=dp(shortRail?5:10), vertical=dp(shortRail?4:12);
            tabs.setPadding(side,vertical,side,vertical);
            tabs.setBackground(edged(BAR,Gravity.END));
        }
        else { tabs.setPadding(dp(4), dp(4), dp(4), dp(6)); tabs.setBackground(edged(BAR, Gravity.TOP)); }
        for (int i = 0; i < TABS.length; i++) {
            String[] t = TABS[i];
            boolean on = current.equals(t[0]);
            boolean brief=shortRail || (rail ? getResources().getConfiguration().fontScale>1.45f : textWidth()<210);
            Button b = button(brief ? (i==0?"Wires":"Print") : t[1], () -> openTab(t[0]), false);
            b.setTextColor(on ? INK : SUB); b.setContentDescription(t[2] + (on ? ", open" : ""));
            android.graphics.drawable.Drawable glyph = getDrawable(TAB_ICONS[i]).mutate(); glyph.setTint(on ? INK : SUB);
            b.setBackground(press(shape(on && rail ? ACCENT_BG : 0, 12), 12));
            b.setSelected(on);
            if (on) openIndex = i;
            if (shortRail) {
                b.setTextSize(13);
                b.setGravity(Gravity.CENTER);
                b.setPadding(dp(4),dp(4),dp(4),dp(4));
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(null,glyph,null,null);
                b.setCompoundDrawablePadding(dp(2));
                b.setMinHeight(dp(60));
                b.setMinimumHeight(dp(60));
                LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(-1,-2);
                cell.bottomMargin=dp(4);
                tabs.addView(b,cell);
                continue;
            }
            if (rail) {
                b.setTextSize(15); b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START); b.setPadding(dp(14), 0, dp(8), 0);
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph, null, null, null); b.setCompoundDrawablePadding(dp(12));
                b.setMinHeight(dp(52)); b.setMinimumHeight(dp(52));
                LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(-1, -2); pr.bottomMargin = dp(4); tabs.addView(b, pr); continue;
            }
            // Narrow Plex Condensed labels shrink to fit instead of being cut (large mode, 360dp phones).
            // the label wraps and the bar grows at a large system font (130–200 %), it is never cut or shrunk below 11 sp
            if (shortWindow()) {
                b.setTextSize(14); b.setPadding(dp(4),dp(2),dp(4),dp(2));
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
                b.setCompoundDrawablePadding(dp(6));
                tabs.addView(b,new LinearLayout.LayoutParams(0,-2,1f));
                continue;
            }
            b.setTypeface(Theme.condensed); b.setTextSize(12); b.setPadding(dp(1), dp(8), dp(1), dp(2));
            b.setCompoundDrawablesWithIntrinsicBounds(null, glyph, null, null); b.setCompoundDrawablePadding(dp(2));
            b.setMinHeight(dp(62)); b.setMinimumHeight(dp(62));
            tabs.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        // Place the marker after the selected tab has been measured.
        android.widget.FrameLayout holder = new android.widget.FrameLayout(this);
        holder.addView(tabs, new android.widget.FrameLayout.LayoutParams(-1, -1));
        View marker = new View(this); marker.setBackground(new Livery(Livery.SLANT, Theme.ACCENT, getResources().getDisplayMetrics().density));
        holder.addView(marker, rail ? new android.widget.FrameLayout.LayoutParams(dp(4), dp(28)) : new android.widget.FrameLayout.LayoutParams(dp(36), dp(4)));
        int to = openIndex;
        LinearLayout row = tabs;
        marker.setVisibility(to < 0 ? View.INVISIBLE : View.VISIBLE);
        if (to >= 0) row.post(() -> {
            View target = row.getChildAt(to);
            if (rail) {
                marker.setTranslationX(dp(shortRail?4:10));
                marker.setTranslationY(target.getTop() + (target.getHeight() - dp(28)) / 2f);
            } else {
                marker.setTranslationY(dp(2));
                marker.setTranslationX(target.getLeft() + (target.getWidth() - dp(36)) / 2f);
            }
        });
        if (rail) {
            android.view.View body = frame.getChildAt(1);
            frame.removeViewAt(1);
            LinearLayout split = row(); split.setGravity(Gravity.TOP);
            split.addView(holder, new LinearLayout.LayoutParams(dp(railWidth()), -1));
            split.addView(body, new LinearLayout.LayoutParams(0, -1, 1));
            frame.addView(split, 1, new LinearLayout.LayoutParams(-1, 0, 1));
        } else frame.addView(holder);
    }

    void menu() {
        List<String> names=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        names.add("Connection tables"); actions.add(this::tables);
        names.add("Connector reference"); actions.add(this::openHandbook);
        if (!Db.s(db.one("cabinets",cabinet),"digest").isEmpty()) {
            names.add("Save work · JSON");
            actions.add(()->MoreScreen.createFile(this,EXPORT_WORK,"application/json",printFileStem()+"-work.json"));
            names.add("Share HTML"); actions.add(this::share);
            names.add("Save HTML with measurements and notes"); actions.add(()->MoreScreen.createFile(this,EXPORT_HTML,"text/html",printFileStem()+".html"));
            names.add(FieldRecords.EXPORT_LABEL);
            actions.add(()->MoreScreen.createFile(this,EXPORT_FIELD,"text/csv",printFileStem()+"-measurements-and-notes.csv"));
        }
        if ("connections".equals(page) && !location.isEmpty()) {
            String point=location;
            names.add("Location note"); actions.add(()->editPoint(point));
        }
        names.add(0,"About"); actions.add(0,this::openAbout);
        choose("Menu",names,actions);
    }

    boolean shortWindow() { return getResources().getConfiguration().screenHeightDp<420; }
    private int railWidth() {
        if (!rail()) return 0;
        float scale=getResources().getConfiguration().fontScale;
        if (shortWindow()) return Math.max(92,Math.min(148,Math.round(76*scale)));
        return Math.max(200,Math.min(256,Math.round(200*scale)));
    }
    int contentWidth() { return getResources().getConfiguration().screenWidthDp-railWidth(); }
    float textWidth() { return contentWidth()/Math.max(1f,getResources().getConfiguration().fontScale); }
    boolean tablet() { return getResources().getConfiguration().smallestScreenWidthDp >= 600; }

    boolean rail() {
        int width=getResources().getConfiguration().screenWidthDp;
        return (shortWindow() && width>=520) || (tablet() && width>=840);
    }

    void quickModes(LinearLayout bar) {
        String theme = "Theme: " + MoreScreen.themeName(this), gloves = "Glove mode: " + (MoreScreen.gloves(this) ? "on" : "off"),
                awake = "Keep screen on: " + (MoreScreen.keepScreen(this) ? "on" : "off");
        if (!tablet()) {
            View.OnClickListener open = v -> sheet(new AlertDialog.Builder(this).setTitle("Quick settings")
                    .setItems(new String[]{theme, gloves, awake}, (d, i) -> { if (i == 0) MoreScreen.cycleTheme(this); else if (i == 1) MoreScreen.toggleGloves(this); else MoreScreen.toggleKeepScreen(this); })
                    .setNegativeButton("Close", null));
            modeButton(bar, R.drawable.ic_glove, "Quick settings: theme, gloves, display" + (MoreScreen.gloves(this) ? ". Glove mode on" : ""), MoreScreen.gloves(this), open);
            return;
        }
        Object[][] modes = {{R.drawable.ic_theme, theme, false, (Runnable) () -> MoreScreen.cycleTheme(this)},
                {R.drawable.ic_glove, gloves, MoreScreen.gloves(this), (Runnable) () -> MoreScreen.toggleGloves(this)},
                {R.drawable.ic_awake, awake, MoreScreen.keepScreen(this), (Runnable) () -> MoreScreen.toggleKeepScreen(this)}};
        for (Object[] m : modes) modeButton(bar, (Integer) m[0], (String) m[1], (Boolean) m[2], v -> ((Runnable) m[3]).run());
    }

    private void modeButton(LinearLayout bar, int glyph, String name, boolean on, View.OnClickListener click) {
        android.widget.ImageButton b=icon(glyph,name,click);
        onBand(b);
        if (on) {
            GradientDrawable frame=outlined(Theme.HEAD_TILE,Theme.HEAD_OK,12);
            frame.setStroke(dp(2),Theme.HEAD_OK); b.setBackground(press(frame,12));
            b.setSelected(true);
        }
        b.setTooltipText(name);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(48), dp(48)); p.rightMargin = dp(6); bar.addView(b, p);
    }

    void onBand(android.widget.ImageButton b) { b.setColorFilter(Theme.HEAD_INK); b.setBackground(press(outlined(Theme.HEAD_TILE, Theme.HEAD_TILE, 12), 12)); }

    android.widget.ImageButton icon(int drawable, String name, View.OnClickListener click) {
        android.widget.ImageButton b = new android.widget.ImageButton(this);
        b.setImageResource(drawable); b.setColorFilter(INK); b.setContentDescription(name);
        b.setBackground(press(outlined(CARD, Theme.LINE, 12), 12)); b.setOnClickListener(click); tactile(b);
        return b;
    }

    View bar(int done, int total, int color) {
        LinearLayout l = row(); l.setBackground(shape(LINE, 4));
        float f = total <= 0 ? 0 : Math.min(1f, (float) done / total);
        View fill = new View(this); fill.setBackground(shape(color, 4));
        l.addView(fill, new LinearLayout.LayoutParams(0, dp(8), f));
        l.addView(new View(this), new LinearLayout.LayoutParams(0, dp(8), 1f - f));
        return l;
    }

    void stat(LinearLayout p, String name, int done, int total, String extra) {
        boolean stack=textWidth()<235 && name.length()>12;
        LinearLayout r = stack ? col() : row();
        boolean full = total > 0 && done >= total;
        r.addView(text(name, 15, INK, false), stack ? lp() : weight());
        // counters in Plex Sans with tabular figures; Mono stays for codes and markers
        r.addView(text(done + " / " + total + (extra.isEmpty() ? "" : "  " + extra), 15, full ? OK : INK, true));
        p.addView(r); space(p, 6); p.addView(bar(done, total, full ? OK : ACCENT), lp()); space(p, 10);
    }

    Button toggle(String s, boolean done, Runnable onClick, int off, int on) {
        Button b = button((done ? "✓ " : "○ ") + s, () -> { popMark = s; onClick.run(); }, false);
        android.text.SpannableString mark = new android.text.SpannableString(b.getText());
        mark.setSpan(iconSpan(done ? on : off, done ? OK : SUB, 22), 0, 1, 0);
        b.setText(mark);
        b.setTextColor(done ? OK : INK);
        GradientDrawable plate = done ? outlined(OK_BG, Theme.OK_LINE, 14) : outlined(ACCENT_BG, Theme.LINE, 14);
        if (done) plate.setStroke(dp(2), OK); // done reads from across the cabinet: a firm green edge, ✓ and the word
        b.setBackground(press(plate, 14));
        if (done && s.equals(popMark)) pop(b);
        return b;
    }

    android.text.style.ReplacementSpan iconSpan(int icon, int color, int sizeDp) {
        android.graphics.drawable.Drawable d = getDrawable(icon).mutate(); d.setTint(color); int px = dp(sizeDp); d.setBounds(0, 0, px, px);
        return new android.text.style.ReplacementSpan() {
            @Override public int getSize(android.graphics.Paint p, CharSequence t, int start, int end, android.graphics.Paint.FontMetricsInt fm) { return px; }
            @Override public void draw(android.graphics.Canvas c, CharSequence t, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint p) {
                c.save(); c.translate(x, top + (bottom - top - px) / 2f); d.draw(c); c.restore();
            }
        };
    }

    static <T extends TextView> T fit(T b) {
        int sp = Math.round(b.getTextSize() / b.getResources().getDisplayMetrics().scaledDensity);
        // nothing to shrink at 11sp or less (the platform refuses a range whose ends are equal)
        if (sp > 11) b.setAutoSizeTextTypeUniformWithConfiguration(11, sp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        return b;
    }

    private void openAbout() {
        if (!"about".equals(page)) push("about");
    }

    private void aboutScreen() {
        title(content,"Wiring Workbench");
        label(content,"Offline wiring checklists and label preparation.");
        label(content,"Copyright 2026 Ilya Mikhailovich Pakhmutov");
        item(content,"Apache License 2.0","",()->showNotice("Apache License 2.0","LICENSE"));
        item(content,"Third-party notices","",()->showNotice("Third-party notices","notices/THIRD_PARTY.txt"));
        item(content,"IBM Plex font license","",()->showNotice("IBM Plex font license","notices/IBM-Plex-OFL.txt"));
    }

    private void showNotice(String title, String path) {
        try {
            alert(title,new String(BundledAssets.read(this,path),java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            alert(title,"The license text could not be opened.");
        }
    }

    private void pick(int request,String mime) {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        try { startActivityForResult(i,request); }
        catch (ActivityNotFoundException e) { alert("No file selected","No file picker is available on this device."); }
    }
    private LinearLayout wireSummary;
    private void wires() {
        title(content,unassigned?"Unassigned":location.isEmpty()?"Search conductors":pointLabel(location));
        wireSummary=card(content);
        boolean allWires=location.isEmpty();
        final List<ContentValues> rows;
        if (allWires) {
            rows=db.wires(cabinet);
            if (unassigned) rows.removeIf(w->!EndpointIndex.unassigned(w));
        }
        else {
            EndpointIndex.Entry entry=EndpointScreen.index(this).get(location);
            rows=db.endpointWires(cabinet,entry==null?java.util.Collections.emptyList():entry.wireIds);
        }
        rows.sort((allWires?searchOrder:connectionOrder).comparator(Db::id,this::localContact));
        updateSummary(rows);
        if (!allWires) {
            Map<String,String> notes=db.pointNotes(cabinet);
            String point=location, note=notes.get(point), common=EndpointIndex.base(point);
            if (!point.equals(common) && notes.containsKey(common))
                item(content,"General note · "+common,notes.get(common),()->editPoint(common));
            if (note!=null) item(content,"Needs attention",note,()->editPoint(point));
        }
        if (!location.isEmpty()) btn(content,"Label this location",()->{
            Map<Long,Integer> ends=new HashMap<>();
            for(ContentValues w:rows) ends.put(Db.id(w),localEnds(w));
            PrintScreen.selectFor(this,rows,ends);
        },false);
        if (!allWires) space(content,8);
        if (rows.isEmpty()) { label(content,"The connection table is empty. Import HTML or CSV."); return; }
        LinearLayout list=col();
        content.addView(WiresScreen.searchField(this,"Search cable, wire, contact, or note",wireSearch,q->wireSearch=q,()->fill(list,rows)),lp());
        space(content,8);
        boolean stack=textWidth()<510;
        LinearLayout filters=stack?col():row();
        filters.addView(EndpointScreen.filters(this,onlyOpen,onlyNotes,choice->{
            onlyOpen="left".equals(choice);
            onlyNotes="notes".equals(choice);
            wireShow=CONNECTION_PAGE;
            render();
        }),stack?lp():weight());
        ConnectionOrder[] orders=ConnectionOrder.values();
        String[] labels={orders[0].label,orders[1].label,orders[2].label};
        String title=allWires?"Conductor order":"Wiring order";
        ConnectionOrder current=allWires?searchOrder:connectionOrder;
        Button sort=button(current.label+" ▾",()->{},false);
        sort.setContentDescription(title+" · "+current.label);
        sort.setOnClickListener(v->new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(labels,(allWires?searchOrder:connectionOrder).ordinal(),(dialog,choice)->{
                    dialog.dismiss();
                    ConnectionOrder selected=orders[choice];
                    if (selected==(allWires?searchOrder:connectionOrder)) return;
                    if (allWires) searchOrder=selected;
                    else connectionOrder=selected;
                    Theme.prefs(this).edit().putString(allWires?"searchOrder":"connectionOrder",selected.name()).apply();
                    sort.setText(selected.label+" ▾");
                    sort.setContentDescription(title+" · "+selected.label);
                    wireShow=CONNECTION_PAGE;
                    rows.sort(selected.comparator(Db::id,this::localContact));
                    fill(list,rows);
                }).setNegativeButton("Cancel",null).show());
        if (stack) space(filters,4);
        filters.addView(sort,stack?lp():new LinearLayout.LayoutParams(-2,-2));
        content.addView(filters,lp());
        space(content,8); content.addView(list,lp()); fill(list,rows);
    }
    private void updateSummary(List<ContentValues> rows) {
        int complete=0, operations=0, done=0, unknown=0;
        for (ContentValues row:rows) {
            if (ConnectionTable.unknown(row)) unknown++;
            ConnectionProgress state=visibleState(row);
            if (state.complete()) complete++;
            operations+=state.required(); done+=state.done();
        }
        wireSummary.removeAllViews();
        if (location.isEmpty()) stat(wireSummary,"Connections complete",complete,rows.size(),"");
        stat(wireSummary,location.isEmpty()?"Operations complete":"Complete",done,operations,"");
        if (unknown>0) wireSummary.addView(text("Check the operation type against the source · "+unknown,14,WARN,true));
    }
    static ConnectionProgress state(ContentValues w) { return new ConnectionProgress(w,0); }
    private ConnectionProgress visibleState(ContentValues row) {
        return new ConnectionProgress(row,localEnds(row));
    }
    private int localEnds(ContentValues row) { return EndpointIndex.ends(row,location); }
    private String localContact(ContentValues row) {
        if (location.isEmpty()) return WiresScreen.designation(row);
        int ends=localEnds(row);
        return Db.s(row,(ends&1)!=0?"from_pin":"to_pin").trim();
    }
    void openConnections(String point) { openConnections(point,false); }
    void openConnections(String point,boolean noPoint) {
        if (!location.equals(point) || noPoint!=unassigned) { expandedConnections.clear(); files.undo=null; }
        unassigned=noPoint;
        EndpointIndex.Entry entry=point.isEmpty()?null:EndpointScreen.index(this).get(point);
        onlyNotes=endpointOnlyNotes && (noPoint || entry!=null && entry.hasWireNote);
        onlyOpen=endpointOnlyOpen && (noPoint || entry!=null);
        location=point; wireSearch=""; wireShow=CONNECTION_PAGE; push("connections");
    }
    void importTable() { pick(IMPORT_TABLE,"*/*"); }
    private String pointLabel(String point) {
        EndpointIndex.Entry entry=EndpointScreen.index(this).get(point);
        return entry==null?point:entry.label;
    }
    private void editPoint(String point) {
        long id=cabinet;
        String original=db.pointNotes(id).getOrDefault(point,"");
        FieldRecords.editNote(this,point,"Location note · "+pointLabel(point),original,(previous,value)->{
            if (!db.updatePointNote(id,point,previous,value))
                throw new IllegalStateException("The record changed. Copy your entry and reopen the location.");
            endpointCache=null;
            render();
        });
    }
    void factoryCatalog() {
        try {
            org.json.JSONArray types = FactoryTables.types(this);
            List<String> labels = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            for (int i=0; i<types.length(); i++) {
                org.json.JSONObject type = types.getJSONObject(i);
                labels.add(type.getString("name"));
                actions.add(()->factoryVariants(type));
            }
            choose("Choose an example",labels,actions);
        } catch(Exception e) { alert("Example catalog unavailable",e.getMessage()); }
    }
    private void factoryVariants(org.json.JSONObject type) {
        try {
            List<String> labels = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            org.json.JSONArray revisions = type.getJSONArray("revisions");
            for (int i=0; i<revisions.length(); i++) {
                org.json.JSONObject r = revisions.getJSONObject(i);
                String title=type.getString("designation")+" · "+r.getString("title");
                String advisory=r.optString("advisory");
                labels.add(r.getString("title")+" · "+r.getInt("count")+" connections"+
                        (advisory.isEmpty()?"":"\n"+advisory));
                actions.add(()->install(()->ConnectionTable.read(FactoryTables.bytes(this,r),title)));
            }
            choose(type.getString("name")+" · revision",labels,actions);
        } catch(Exception e) { alert("Revisions unavailable",e.getMessage()); }
    }
    private void tables() {
        List<String> labels=new ArrayList<>(); List<Runnable> actions=new ArrayList<>();
        labels.add("Open a sample panel"); actions.add(this::factoryCatalog);
        labels.add("Import HTML, CSV, or a work copy (JSON)…"); actions.add(()->pick(IMPORT_TABLE,"*/*"));
        if (!Db.s(db.one("cabinets",cabinet),"digest").isEmpty()) {
            labels.add("New panel from this table"); actions.add(()->newCabinet(""));
        }
        for (ContentValues c:db.rows("cabinets","digest<>?",new String[]{""},"id DESC",null)) {
            String digest=Db.s(c,"digest");
            String shortHash=digest.substring(0,Math.min(8,digest.length()));
            labels.add(Db.title(c)+" · "+shortHash+(Db.id(c)==cabinet?" ✓":"")); actions.add(()->select(Db.id(c)));
        }
        if (!Printing.jobs(db,1).isEmpty()) {
            labels.add("Labeling without a table"); actions.add(()->{ select(1);openTab("print"); });
        }
        choose("Connection tables",labels,actions);
    }
    private void newCabinet(String previous) {
        long source=cabinet;
        ContentValues base=db.one("cabinets",source);
        if (!mayOperate() || Db.s(base,"digest").isEmpty()) return;
        LinearLayout form=form();
        label(form,Db.s(base,"name"));
        label(form,"The new panel has its own marks, measurements, notes, and queue. Work on this panel is kept separately.");
        EditText number=field(form,"Panel or work order number",previous,false,false);
        number.setSingleLine(true);
        android.widget.TextView problem=text("",14,Theme.WARN,true);
        problem.setVisibility(View.GONE);
        problem.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(problem);
        AlertDialog prompt=sheet(new AlertDialog.Builder(this).setTitle("New panel")
                .setView(scroll(form)).setNegativeButton("Cancel",null).setPositiveButton("Create",null));
        numberPrompt=prompt;
        numberInput=number;
        prompt.setOnDismissListener(d->{
            if (numberPrompt==prompt) { numberPrompt=null; numberInput=null; }
        });
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if (!mayOperate() || cabinet!=source || numberPrompt!=prompt) { prompt.dismiss(); render(); return; }
            try {
                String serial=WorkCopy.number(str(number));
                if (ConnectionTable.hasSerial(db,Db.s(base,"source_sha"),serial)) {
                    problem.setText("This number already exists. Open the panel from the list.");
                    problem.setVisibility(View.VISIBLE);
                    return;
                }
                prompt.dismiss();
                install(()->TableSnapshot.read(db,source).newCabinet(serial));
            } catch (IllegalArgumentException e) {
                problem.setText(e.getMessage());
                problem.setVisibility(View.VISIBLE);
            }
        });
    }

    void select(long id) {
        files.undo=null;
        if (numberPrompt!=null) numberPrompt.dismiss();
        printJob=-1;
        files.tableRequest++;
        clearPendingTable();
        scroller=null; scrollMemory.clear(); endpointCache=null;
        expandedConnections.clear();
        unassigned=endpointOnlyNotes=onlyNotes=false;
        endpointGroup=-1; endpointSearch=""; endpointLimit=PAGE; endpointOnlyOpen=false; cabinet=id; Theme.prefs(this).edit().putLong("table",id).apply(); printSelection.clear(); location=""; wireSearch=""; printSearch=""; wireShow=CONNECTION_PAGE; onlyOpen=false; openTab("wires");
    }
    private void clearPendingTable() {
        files.pendingTable=null;
        if (tablePrompt!=null) tablePrompt.dismiss();
        tablePrompt=null;
    }

    /** Keep parsed data in the retained session. Dialogs always belong to the currently resumed activity. */
    private void showPendingTable() {
        ConnectionTable table=files.pendingTable;
        if (table==null || (tablePrompt!=null && tablePrompt.isShowing())) return;
        if (!mayOperate()) { clearPendingTable(); return; }
        String message=table.title()+" · connections: "+table.rows.size();
        if (!table.serial.isEmpty() && table.existingId<0 && ConnectionTable.hasSerial(db,table.source(),table.serial))
            message+="\nThis panel number already exists. The import opens as a separate copy and keeps the existing marks.";
        if (table.unknownOperations>0)
            message+="\nOperations to review: "+table.unknownOperations+
                    ". Existing marks were kept. These rows remain available for viewing.";
        boolean existing=table.existingId>0;
        if (existing) message+="\nThis file is already loaded. Existing marks and measurements will be kept.";
        tablePrompt=sheet(new AlertDialog.Builder(this).setTitle(existing?"Open the saved table?":"Import this table?")
                .setMessage(message)
                .setOnCancelListener(d->{ if (files.pendingTable==table) files.pendingTable=null; })
                .setNegativeButton("Cancel",(d,w)->{ if (files.pendingTable==table) files.pendingTable=null; })
                .setPositiveButton(existing?"Open":"Import",(d,w)->{
                    if (files.pendingTable!=table || files.active!=this) return;
                    clearPendingTable();
                    install(()->table);
                }));
    }

    private void install(Callable<ConnectionTable> source) {
        clearPendingTable();
        long request=++files.tableRequest;
        work(()->{
            ConnectionTable table=source.call();
            if(request!=files.tableRequest || !mayOperate())return -1L;
            return table.install(db);
        },(a,id)->{
            if (id<=0) return;
            if ((a.fieldDraft!=null && a.fieldDraft.dialog.isShowing())
                    || (a.numberPrompt!=null && a.numberPrompt.isShowing())) {
                a.toast("The table is saved. Open it from the table list when ready.");
                return;
            }
            a.select(id);
        },true,a->request==a.files.tableRequest);
    }
    private void fill(LinearLayout box,List<ContentValues> wires) {
        box.removeAllViews(); int count=0;
        boolean matching=false;
        for (ContentValues w:wires) {
            if ((!location.isEmpty() && localEnds(w)==0) || !WiresScreen.searchMatches(w,wireSearch)) continue;
            if (onlyNotes && Db.s(w,"field_note").trim().isEmpty()) continue;
            matching=true;
            if (onlyOpen && visibleState(w).complete()) continue;
            if (++count>wireShow) continue;
            WiresScreen.connectionRow(this,box,w,localEnds(w),state(w),key->mark(w,key,box,wires));
        }
        if (count==0) {
            label(box,onlyOpen && matching?"All operations in this filter are marked complete.":
                    onlyNotes?"There are no conductors with notes in this filter.":"No matches found.");
            return;
        }
        label(box,"Showing "+Math.min(count,wireShow)+" of "+count);
        if(count>wireShow) btn(box,"Show another "+Math.min(CONNECTION_PAGE,count-wireShow),()->{wireShow+=CONNECTION_PAGE;fill(box,wires);},false);
    }
    private void showUndo() {
        if (undoBar!=null) root.removeView(undoBar);
        undoBar=null;
        MarkAction last=files.undo;
        if (last==null || last.cabinet!=cabinet || db.dataVersion()!=last.version) {
            files.undo=null;
            return;
        }
        undoBar=last.bar(this,()->{
            if (files.undo!=last || !mayOperate() || last.cabinet!=cabinet || !"connections".equals(page)) return;
            if (markTouch.duplicate(this)) return;
            try {
                if (!db.changeMark(cabinet,last.wire,last.field,last.on,last.version))
                    toast("The marks have changed. Check the current state.");
            } catch (android.database.sqlite.SQLiteException e) {
                toast("Could not undo the mark.");
                return;
            }
            files.undo=null;
            endpointCache=null;
            seenVersion=db.dataVersion();
            render();
        });
        root.addView(undoBar,lp());
    }

    private void mark(ContentValues w,String key,LinearLayout box,List<ContentValues> all) {
        if (!mayOperate()) {render();return;}
        if (!"connections".equals(page) || !Long.valueOf(cabinet).equals(w.getAsLong("cabinet_id"))) return;
        if (markTouch.duplicate(this)) {toast("Double tap. One conductor was marked.");return;}
        if (refreshWindow()) {
            render();
            toast("The table changed in another window. Check the marks.");
            return;
        }
        long version=seenVersion;
        if (!Db.b(w,key)) { applyMark(w,key,true,version,box,all); return; }
        removePrompt=sheet(new AlertDialog.Builder(this).setTitle("Clear the mark?")
                .setMessage(MarkAction.describe(w,key)).setNegativeButton("Cancel",null)
                .setPositiveButton("Clear mark",(dialog,which)->applyMark(w,key,false,version,box,all)));
        removePrompt.setOnDismissListener(dialog->{if (removePrompt==dialog) removePrompt=null;});
    }

    private void applyMark(ContentValues w,String key,boolean on,long version,LinearLayout box,List<ContentValues> all) {
        if (closing || !mayOperate() || !"connections".equals(page)
                || !Long.valueOf(cabinet).equals(w.getAsLong("cabinet_id"))) return;
        try {
            if (!db.changeMark(cabinet,Db.id(w),key,!on,version)) {
                endpointCache=null;
                seenVersion=db.dataVersion();
                render();
                toast("The marks changed. Check the current state.");
                return;
            }
        } catch (android.database.sqlite.SQLiteException e) {
            toast("Could not save the mark. Check available storage.");
            return;
        }
        seenVersion=version+1;
        w.put(key,on?1:0);
        files.undo=new MarkAction(cabinet,w,key,on,seenVersion);
        markTouch.committed(onlyOpen && visibleState(w).complete());
        if (EndpointIndex.unassigned(w)) endpointCache=null;
        else EndpointIndex.updateMark(endpointCache,w,key,on);
        updateSummary(all); fill(box,all);
        showUndo();
    }

    private void manual() {
        long selectedCabinet=cabinet;
        LinearLayout form=form();
        EditText input=field(form,"One marker per paragraph. Leave a blank line between markers.", "",false,true);
        AlertDialog dialog=sheet(new AlertDialog.Builder(this).setTitle("Manual markers").setView(scroll(form)).setNegativeButton("Cancel",null)
                .setPositiveButton("Create job",null));
        new FieldRecords.Draft(this,dialog,null,input,null,null);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!mayOperate() || cabinet!=selectedCabinet){dialog.dismiss();render();return;}
            try {
                printJob=ManualMarkers.create(db,selectedCabinet,str(input));
                dialog.dismiss();
                push("printJob");
            } catch (IllegalArgumentException e) { input.setError(e.getMessage()); }
            catch (android.database.sqlite.SQLiteException e) { input.setError("Could not save the job."); }
        });
    }

    private String html(long id) { return TableSnapshot.read(db,id).html(false); }
    private void share() {
        long id=cabinet;
        work(()->ShareProvider.publish(this,html(id)),(a,uri)->{
            Intent i=new Intent(Intent.ACTION_SEND).setType("text/html").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri("Wiring",uri)); a.startActivity(Intent.createChooser(i,"Share the connection table"));
        },true);
    }
    private <T> void work(Callable<T> task,java.util.function.BiConsumer<MainActivity,T> done,boolean needsAccess) {
        work(task,done,needsAccess,a->true);
    }
    private <T> void work(Callable<T> task,java.util.function.BiConsumer<MainActivity,T> done,
                          boolean needsAccess,java.util.function.Predicate<MainActivity> current) {
        if (needsAccess && !mayOperate()) {render();return;}
        fileTasks++;
        new Thread(()->{
            try {
                if (needsAccess && !mayOperate()) return;
                T result=task.call();
                runOnUiThread(()->files.deliver(a->{
                    if (!current.test(a)) return;
                    if (needsAccess && !a.mayOperate()) {a.render();return;}
                    try { done.accept(a,result); }
                    catch (ActivityNotFoundException e) {
                        a.alert("Operation failed","No app can share this file.");
                    }
                }));
            } catch (Exception e) {
                String message=String.valueOf(e.getMessage());
                runOnUiThread(()->files.deliver(a->{
                    if (current.test(a) && (!needsAccess || a.mayOperate())) a.alert("Operation failed",message);
                }));
            } finally { runOnUiThread(()->{if(--fileTasks==0 && closing)db.close();}); }
        },"wiring-files").start();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        PendingExports.Target target=exports.take(request);
        if (result!=RESULT_OK || data==null) return;
        Uri uri=data.getData(); if(uri==null) return;
        if (!mayOperate()) {render();return;}
        if((request==EXPORT_FIELD || request==EXPORT_HTML || request==EXPORT_WORK || request==EXPORT_PRINT) && target==null){
            toast("Choose the export file again.");return;
        }
        long id=target==null?cabinet:target.cabinet;
        if (request==IMPORT_TABLE) {
            clearPendingTable();
            long sequence=++files.tableRequest;
            work(()->{
                String name="Connection table";
                try(android.database.Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
                    if(c!=null && c.moveToFirst() && c.getString(0)!=null) name=c.getString(0);
                }
                return ConnectionTable.openOrRead(db,MoreScreen.read(this,uri),name);
            },(a,table)->{
                a.files.pendingTable=table;
                a.showPendingTable();
            },true,a->sequence==a.files.tableRequest);
        } else if (request==EXPORT_WORK) work(()->{
            MoreScreen.write(this,uri,TableSnapshot.read(db,id).copy());
            return "Work saved. Open the copy from Connection tables.";
        },MainActivity::toast,true);
        else if (request==EXPORT_HTML) work(()->{
            String backup=TableSnapshot.read(db,id).html(true);
            MoreScreen.write(this,uri,backup);
            return "HTML with measurements saved.";
        },MainActivity::toast,true);
        else if (request==EXPORT_FIELD) work(()->{
            MoreScreen.write(this,uri,TableSnapshot.read(db,id).report(db));
            return "Measurements and notes saved.";
        },MainActivity::toast,true);
        else try {
            if (request==EXPORT_PRINT) PrintScreen.exported(this,uri,target);
            if (request==EXPORT_USB) {MoreScreen.write(this,uri,UsbDiagnostics.report(UsbDiagnostics.hostSupported(this),UsbDiagnostics.phone(),UsbDiagnostics.scan(this),usbShowSerial)+"\n"+usbProbe);toast("Report saved.");}
        } catch(Exception e) { alert("Could not save the file.",e.getMessage()); }
    }
}
