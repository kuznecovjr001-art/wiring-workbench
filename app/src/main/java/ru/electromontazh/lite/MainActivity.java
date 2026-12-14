package ru.electromontazh.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline workplace of the cabinet fitter. All work is stored in SQLite on the device.
 * The same electrical connection is ONE record shown from both of its ends.
 */
public final class MainActivity extends Activity {
    /** Short names of the current palette, refreshed by {@link #syncColors} when the theme changes. */
    static int BG, CARD, INK, SUB, BAR, ACCENT, ACCENT_BG, LINE, OK, OK_BG, WARN, WARN_BG, BAD, BAD_BG, SIGNAL;
    static { syncColors(); }
    static void syncColors() {
        BG = Theme.BG; CARD = Theme.SURFACE; INK = Theme.INK; SUB = Theme.SUB; BAR = Theme.BAR;
        ACCENT = Theme.STEEL; ACCENT_BG = Theme.ELEVATED; LINE = Theme.TRACK;
        OK = Theme.OK; OK_BG = Theme.OK_BG; WARN = Theme.WARN; WARN_BG = Theme.WARN_BG; BAD = Theme.BAD; BAD_BG = Theme.BAD_BG;
        SIGNAL = Theme.ACCENT;
    }
    static final int REQ_PARTS = 20, REQ_WIRES = 21, REQ_PASSPORT = 25, EXPORT_BACKUP = 22, IMPORT_BACKUP = 23,
            EXPORT_PASSPORT = 24, EXPORT_PARTS = 26, EXPORT_WIRES = 27, EXPORT_ERRORS = 28;
    static final int EXPORT_PRINT = 29, EXPORT_USB = 30, EXPORT_PROGRESS = 31, IMPORT_3D = 32, EXPORT_DOC_PDF = 33, EXPORT_DOC_DOCX = 34,
            EXPORT_INSPECTIONS_CSV = 36, EXPORT_INSPECTIONS_JSON = 37, IMPORT_PHOTO = 38, IMPORT_CABINET_3D = 39, EXPORT_JOURNAL_XLSX = 40, IMPORT_TYPE = 41, EXPORT_REPORT = 42, EXPORT_FIELD = 45;
    static final int PAGE = 100;
    /** UTF-8 byte order mark so that Excel opens exported CSV with Cyrillic correctly. */
    static final String BOM = String.valueOf((char) 0xFEFF);
    static final long AUTO_BACKUP_INTERVAL = 6L * 3600 * 1000;

    Db db;
    long cabinet = -1, node = -1;
    String page = "home", section = "wires", device = "";
    String wireFilter = "all", nodeWireFilter = "all", partFilter = "all", wireSearch = "", otherFilter = "";
    final CabinetLinks.State links=new CabinetLinks.State();
    final InternalConnectionsScreen.State internalConnections = new InternalConnectionsScreen.State();
    int endpointGroup;
    boolean byCable = false, deviceList = false, compact = true, sectionAuto = true;
    int stage = 0;
    boolean hideCompleted = false;
    long contactMovedAt = -1;
    // Null means the local contact search is closed. Queue and cabinet searches are independent.
    String pinSearch;
    int contactVersion;
    int wireShow = PAGE;
    long highlightWire = -1;
    boolean highlightPending;
    /** Print batch under construction ("wireId:A") and the job opened on the print screen. */
    final MarkerDraft printSelection=new MarkerDraft(this);
    long printJob = -1;
    final PrintForm printForm=new PrintForm();
    MarkerEditor markerEditor;
    final PendingExports exports=new PendingExports();
    String printSearch = "";
    boolean printPickedOnly;
    int printShown=PrintScreen.PAGE;
    boolean usbShowSerial = false;
    /** Last T-1000 link check log (identification / status probe), appended to the USB report. */
    String usbProbe = "";
    /** «Подключение по жилам»: queue scope (see WireByWireScreen.open), the wire on the card, only not finished ones. */
    String wireScope = "";
    long wireCurrent = -1;
    java.util.function.Consumer<ContentValues> queueHeading;
    boolean wireOpen = true;
    /** «Подключение по жилам»: the fitter's search (cable, core, device, contact) and «Только проблемы». */
    String wireQuery = "";
    boolean wireProblems;
    /** Per wire of this render: {@link Db#FLAG_REMARK} | {@link Db#FLAG_MISMATCH} | {@link Db#FLAG_CHECKED}; null off the wire card. */
    java.util.Map<Long, Integer> wireFlags;
    String undoLabel;
    /** The journal line «Отменить» reverts: the one the fitter saw, not whatever is latest by the second tap. */
    long undoId = -1;
    String undoKey="";
    /** Undo strip already slid in for this label; the mark that pops when its toggle comes back checked. */
    String undoShown, popMark;
    LinearLayout undoBar;
    /** Where Back returns: a screen with the object and tab it showed (typed, saved across a process restart). */
    static final class Place {
        final String page, device, section; final long node; final int stage;
        String contact="", other="", filter="all", pinSearch;
        Bundle model;
        long highlight=-1;
        int limit=PAGE;
        boolean hidden;
        Place(String page, long node, String device, String section, int stage) { this.page = page; this.node = node; this.device = device; this.section = section; this.stage = stage; }
        String encode() {
            return new org.json.JSONArray().put(page).put(node).put(device).put(section).put(stage)
                    .put(contact).put(other).put(filter).put(highlight).put(limit).put(hidden).put(pinSearch).toString();
        }
        static Place decode(String s) {
            try {
                if (s.startsWith("[")) {
                    org.json.JSONArray f=new org.json.JSONArray(s);
                    Place p=new Place(f.getString(0),f.getLong(1),f.getString(2),f.getString(3),f.getInt(4));
                    p.contact=f.optString(5,""); p.other=f.optString(6,""); p.filter=f.optString(7,"all");
                    p.highlight=f.optLong(8,-1); p.limit=Math.max(1,f.optInt(9,PAGE)); p.hidden=f.optBoolean(10);
                    if (!f.isNull(11)) p.pinSearch=f.getString(11);
                    return p;
                }
                String[] f=s.split("\u001f",-1);
                return new Place(f[0],Long.parseLong(f[1]),f[2],f[3],f.length>4?Integer.parseInt(f[4]):0);
            } catch (org.json.JSONException|RuntimeException e) { return null; }
        }
    }
    final List<Place> navigation = new ArrayList<>();

    /** Remember the current place before going somewhere else. */
    void remember() {
        Place p=new Place(page,node,device,section,stage);
        if (CabinetScreen.PAGE.equals(page) || (view3d.card && UdxScreen.SECTION.equals(section)
                && ("nodes".equals(page) || "device".equals(page)))) {
            p.model=new Bundle();
            view3d.save(p.model);
            p.model.putString("selectedModel",model3dSelection);
            p.model.putString("selectedPart",model3dPos);
            p.model.putString("selectedMesh",model3dNode);
        }
        if (CabinetLinks.CONTACT.equals(page) || "nodes".equals(page) || "device".equals(page)) {
            p.contact=links.contact; p.other=otherFilter; p.filter=nodeWireFilter;
            p.highlight=highlightWire; p.limit=wireShow; p.hidden=hideCompleted; p.pinSearch=pinSearch;
        }
        navigation.add(p);
    }
    final Set<String> expanded = new HashSet<>();
    /** «Состав шкафа»: search text and the node whose branch the tablet column last opened. */
    String treeSearch = "";
    long treeRevealed = -1;
    /** Objects picked for «Печать выбранных» in the tree and in «Расключение», in the order picked. */
    final Set<String> picked = new java.util.LinkedHashSet<>();
    boolean picking;
    /** Cabinet the pick belongs to; another cabinet starts with an empty pick (DocsScreen.picked). */
    long pickedCabinet = -1;
    final Map<String, Integer> scrollMemory = new HashMap<>();
    LinearLayout root, content;
    ScrollView scroller;
    final Handler handler = new Handler(Looper.getMainLooper());
    Runnable pendingSearch;
    /** Per-render caches: wires for the passport screen, equipment names by position. */
    List<ContentValues> passportWires;
    Map<String, String> equipNames;
    TextView operationsLabel;
    /** Every listed row is unverified: one notice above the list replaces a badge on each row. */
    boolean allRowsCheck;
    List<ContentValues> displayedWires;
    Map<Long, Integer> displayedAttachments;
    /** UD.X 3D tab: the viewer survives re-renders of the same card and is released when the card is left. */
    UdxModelViewer model3d;
    android.animation.ValueAnimator explodeAnimation;
    CabinetAssets.Load cabinetLoad;
    String shownCabinet="";
    String model3dCode = "", model3dPos = "", model3dNode = "", model3dSelection = "";
    boolean model3dLabel = true, model3dShown;
    SerialEditor serialEditor;
    InspectionDraft inspectionDraft;
    RemarkEditor remarkEditor;
    InkEditor inkEditor;
    android.app.Dialog noteViewer;
    int inkOffset;
    String inkList="";
    /** Whole-cabinet model: selected node, hidden groups (null = package defaults), last view. */
    /** 3D of the cabinet: see {@link CabinetViewState}. */
    final CabinetViewState view3d = new CabinetViewState();
    TwinFinder finder;
    Bundle savedFinder;
    CabinetScreen.Composition composition;
    Bundle savedComposition;
    String unpackError;
    boolean waitingForCabinetModel;
    /** Whole-cabinet model on the whole screen, and how far it is taken apart (0 assembled … 1). */

    /** Object to frame when the cabinet model opens from an object card (used once). */

    /** Cabinet model control: parts the operator hid, the isolated focus (with its surroundings), csv of scene nodes. */

    /** Object card 3D: whole cabinet instead of the object with its neighbours; a connector's detailed model. */

    /** Object the card modes above were chosen for. */

    /** Connection diagram: shown sheet (-1 = the focused device's) and the device to highlight. */
    int schemeSheet = -1; String schemeFocus = "";
    /** Harness drawing shown ("" = the list of harnesses). */
    String harnessName = "";
    /** «Найти» on «Работа»: the next «Расключение» puts the cursor in its search field. */
    boolean focusSearch;
    /** Page shown last: a new page fades in, a re-render of the same page (a mark, a filter) does not blink. */
    /** Link map: edit mode, chosen device, bundle filter, focused panel; pan/zoom kept across re-renders. */
    boolean mapEdit, mapShowAll;
    String mapSelected, mapFilter = "all", mapPanel = "", mapSearch = "";
    /** Documents screen: chosen form and scope; the checksum of the previewed snapshot and the file waiting for a save location. */
    String docForm = "FORM-02", docScope = "", docShown;
    /** The connector or device the documents were opened for: kept while the operator switches between forms. */
    String docObject = "";
    /** Engineering verification: status filter of issues / journal; the check waiting for its photo. */
    String issueFilter = "all";
    long photoFor = -1;
    String photoKey;
    /** Field-level verification: the wire whose eight parameters are open, the queue filter, the field event waiting for its photo. */
    long verifyWire = -1, photoForField = -1;
    /** Remark waiting for its photo from the system picker (survives the process being killed meanwhile). */
    long photoForReport = -1;
    String fieldFilter = "attention";
    /** Source issues: free-text search and the number of pages shown (never a hidden tail). */
    String issueSearch = "";
    int issuePages = 1;
    int docPage;
    Docs.Doc docPending;
    byte[] docBytes;
    final float[] mapMatrix = new float[9];

    // ================================================================ lifecycle

    /** "Крупный режим" for gloves: the whole activity is laid out at a larger density and font scale. */
    @Override protected void attachBaseContext(android.content.Context base) {
        if (!Theme.prefs(base).getBoolean("large", false)) { super.attachBaseContext(base); return; }
        android.content.res.Configuration config = new android.content.res.Configuration(base.getResources().getConfiguration());
        // On a very small window the larger hit targets must not consume the whole work area.
        if (config.screenWidthDp >= 400 && config.screenHeightDp >= 500)
            config.densityDpi = Math.round(config.densityDpi * 1.15f);
        config.fontScale *= 1.1f;
        super.attachBaseContext(base.createConfigurationContext(config));
    }

    FieldRecords.Draft fieldDraft;
    CorrectionForm correction;
    RestoreReview.Preview restoreReview;
    AlertDialog restoreDialog;
    @Override public Object onRetainNonConfigurationInstance() {
        if (restoreReview!=null) return restoreReview;
        if (inspectionDraft!=null) {
            Bundle draft=new Bundle();
            inspectionDraft.save(draft,false);
            return draft;
        }
        if (inkEditor!=null) return new InkEditor.Draft(inkEditor);
        if (remarkEditor!=null) {
            Bundle draft=new Bundle();
            remarkEditor.saveState(draft,false);
            return draft;
        }
        return serialEditor!=null?serialEditor.retained():FieldRecords.snapshot(this);
    }
    boolean mayOperate() { return true; }
    private String pendingPrinter;
    private java.util.function.Consumer<String> granted;
    private final android.content.BroadcastReceiver usbGrant = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent intent) {
            String path = pendingPrinter;
            java.util.function.Consumer<String> action = granted;
            pendingPrinter = null; granted = null;
            if (!mayOperate()) { render(); return; }
            if (path == null || action == null) { render(); return; }
            android.hardware.usb.UsbManager manager = (android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
            android.hardware.usb.UsbDevice device = manager.getDeviceList().get(path);
            if (device != null && manager.hasPermission(device)) action.accept(path);
            else toast("Printer permission was denied.");
        }
    };
    void withPrinter(java.util.function.Consumer<String> action) {
        android.hardware.usb.UsbManager manager = (android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
        List<android.hardware.usb.UsbDevice> found = new ArrayList<>();
        if (manager != null) for (android.hardware.usb.UsbDevice d : manager.getDeviceList().values())
            if (T1000Usb.matches(d.getVendorId(), d.getProductId())) found.add(d);
        if (found.isEmpty()) { alert("Printer not found", "Connect a ProMark T-1000 with a USB OTG adapter."); return; }
        if (found.size() == 1) { access(manager,found.get(0),action); return; }
        List<String> paths = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (android.hardware.usb.UsbDevice d : found) { paths.add(d.getDeviceName()); actions.add(() -> access(manager,d,action)); }
        choose("Choose a T-1000", paths, actions);
    }
    private void access(android.hardware.usb.UsbManager manager, android.hardware.usb.UsbDevice d, java.util.function.Consumer<String> action) {
        if (manager.hasPermission(d)) { action.accept(d.getDeviceName()); return; }
        pendingPrinter = d.getDeviceName(); granted = action;
        if (!UsbDiagnostics.requestPermission(this,pendingPrinter)) { pendingPrinter = null; granted = null; toast("Printer disconnected"); }
    }

    @Override public void onCreate(Bundle saved) {
        Theme.apply(this); syncColors(); Theme.fonts(this);
        setTheme(Theme.dark ? R.style.AppTheme : R.style.AppThemeLight);
        super.onCreate(saved);
        android.content.IntentFilter filter = new android.content.IntentFilter(UsbDiagnostics.ACTION_PERMISSION);
        registerReceiver(usbGrant, filter, getPackageName() + ".USB_GRANT", null,
                android.os.Build.VERSION.SDK_INT >= 33 ? RECEIVER_NOT_EXPORTED : 0);

        if (Theme.prefs(this).getBoolean("keepScreenOn", false)) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String blocked = Db.prepare(this); // copies an older base before its migration; a newer base is not opened at all
        if (blocked != null) {
            TextView t = new TextView(this); t.setText(blocked); t.setTextSize(20); t.setPadding(48, 96, 48, 48);
            setContentView(t);
            return;
        }
        db = new Db(this);
        db.actor = Profiles.current(this);
        // A saved screen is not a request to edit a replacement cabinet with the same numeric id.
        if (saved!=null && saved.getLong("cabinet",-1)>=0 && saved.getString("savedCabinet")!=null
                && !saved.getString("savedCabinet").equals(DisplayedMark.cabinetId(db.one("cabinets",saved.getLong("cabinet"))))) {
            saved=new Bundle();
            toast("Cabinet data changed. Reopen the cabinet and try again.");
        }
        if (saved != null) {
            cabinet = saved.getLong("cabinet", -1); node = saved.getLong("node", -1);
            page = saved.getString("page", "home"); section = saved.getString("section", "wires");
            device = saved.getString("device", ""); wireFilter = saved.getString("filter", "all");
            nodeWireFilter = saved.getString("nfilter", "all"); wireSearch = saved.getString("search", "");
            links.restore(saved);
            internalConnections.restore(saved.getBundle("internalConnections"));
            endpointGroup = saved.getInt("endpointGroup");
            byCable = saved.getBoolean("byCable", false);
            stage = Math.max(0, saved.getInt("stage",0)); hideCompleted = saved.getBoolean("hideCompleted",false);
            pinSearch = saved.getString("pinSearch");
            otherFilter = saved.getString("otherFilter", ""); partFilter = saved.getString("partFilter","all"); sectionAuto=saved.getBoolean("sectionAuto",false);
            ScreenHistory.restore(this,saved);
            highlightWire = saved.getLong("highlight", -1); highlightPending = highlightWire >= 0;
            wireShow = Math.max(1,saved.getInt("wireShow",PAGE));
            printSelection.restore(saved);
            ArrayList<String> pick = saved.getStringArrayList("picked");
            if (pick != null) picked.addAll(pick);
            picking = saved.getBoolean("picking", false); pickedCabinet = saved.getLong("pickedCabinet", -1);
            exports.restore(saved);
            printForm.load(saved);
            printPickedOnly=saved.getBoolean("printPickedOnly");
            printShown=Math.max(PrintScreen.PAGE,saved.getInt("printShown",PrintScreen.PAGE));
            printJob = saved.getLong("printJob", -1); printSearch = saved.getString("printSearch", "");
            wireScope = saved.getString("wireScope", "");
            if (wireScope.startsWith("stage:")) wireScope = "p" + wireScope; // a queue saved by an older version: the same stage of the route
            wireCurrent = saved.getLong("wireCurrent", -1); wireOpen = saved.getBoolean("wireOpen", true);
            wireQuery = saved.getString("wireQuery", ""); wireProblems = saved.getBoolean("wireProblems", false);
            model3dSelection = saved.getString("model3dSelection", "");
            model3dPos = saved.getString("model3dPos", ""); model3dNode = saved.getString("model3dNode", ""); model3dLabel = saved.getBoolean("model3dLabel", true);
            view3d.restore(saved);
            unpackError = saved.getString("unpackError");
        } else view3d.load(Theme.prefs(this));
        if (saved != null) {
            schemeSheet = saved.getInt("schemeSheet", -1); schemeFocus = saved.getString("schemeFocus", ""); harnessName = saved.getString("harnessName", "");
            treeSearch = saved.getString("treeSearch", ""); mapSearch = saved.getString("mapSearch", ""); mapShowAll = saved.getBoolean("mapShowAll", false);
            ArrayList<String> open = saved.getStringArrayList("expanded"); if (open != null) expanded.addAll(open);
            EquipmentScreen.search = saved.getString("equipmentSearch", ""); MontageScreen.search = saved.getString("montageSearch", "");
            mapEdit = saved.getBoolean("mapEdit", false); mapSelected = saved.getString("mapSelected"); mapFilter = saved.getString("mapFilter", "all"); mapPanel = saved.getString("mapPanel", "");
            docForm = saved.getString("docForm", "FORM-02"); docScope = saved.getString("docScope", ""); docPage = saved.getInt("docPage", 0); docObject = saved.getString("docObject", ""); issueFilter = saved.getString("issueFilter", "all");
            photoKey=saved.getString("photoKey");
            verifyWire = saved.getLong("verifyWire", -1); photoForField = saved.getLong("photoForField", -1); photoForReport = saved.getLong("photoForReport", -1); photoFor = saved.getLong("photoFor", -1); fieldFilter = saved.getString("fieldFilter", "attention");
            issueSearch = saved.getString("issueSearch", ""); issuePages = saved.getInt("issuePages", 1);
        }
        if (!OwnerFileJob.attach(this)) openWorkspace(saved);
    }

    void openWorkspace(Bundle saved) {
        if (saved == null && db.cabinets().size() == 1) {
            cabinet = Db.id(db.cabinets().get(0)); page = "desk";
        }
        if (cabinet != -1 && db.one("cabinets", cabinet) == null) { cabinet = -1; page = "home"; }
        if (cabinet != -1) WireByWireScreen.loadSkipped(this, cabinet);
        if (cabinet != -1) { String fix = TypeStore.sync(this, db, cabinet); if (fix != null) toast(fix); }
        if (node != -1 && db.one("assemblies", node) == null) node = -1;
        if (saved != null && cabinet >= 0 && saved.getLong("undoId", -1) >= 0) {
            ContentValues last = db.lastUndoable(cabinet);
            if (last != null && Db.id(last) == saved.getLong("undoId")
                    && db.undoKey(cabinet,last).equals(saved.getString("undoKey"))) {
                MontageScreen.showUndo(this);
                WireByWireScreen.returnTo = saved.getLong("returnTo", -1);
            }
        }
        if (saved!=null) {
            inkList=saved.getString("inkList","");
            inkOffset=Math.max(0,saved.getInt("inkOffset"));
        }
        if (saved!=null && CabinetScreen.PAGE.equals(page)) {
            savedFinder=saved.getBundle(TwinFinder.SAVED);
            if (view3d.full) savedComposition=saved.getBundle("composition");
        }
        render();
        savedFinder=null;
        FieldRecords.restore(this,saved,this::render,null,null);
        SerialEditor.restore(this,saved);
        RemarkEditor.restore(this,saved);
        InkEditor.restore(this,saved);
        MarkerEditor.restore(this,saved);
        InspectionDraft.restore(this,saved);
        CorrectionForm.restore(this,saved);
        if (getLastNonConfigurationInstance() instanceof RestoreReview.Preview preview) preview.show(this);
        if (saved == null && !Theme.prefs(this).getBoolean("noticeShown", false)) MoreScreen.showNotice(this);
        // full-screen 3D renders without a scroller (UI2-01: rotation there crashed here)
        if (saved!=null && scroller!=null) {
            ScrollView restored=scroller;
            int scroll=saved.getInt("scrollY",0);
            restored.post(()->{
                if (restored!=scroller || isDestroyed()) return;
                if (CabinetScreen.PAGE.equals(page) && !view3d.selected.isEmpty()) CabinetScreen.revealSelection(this);
                else if (highlightWire<0) ContactSearch.restore(this,restored,scroll);
            });
        }
        // the periodic copy serialises the whole base: off the main thread, and it never blocks the work
        new Thread(() -> { try { MoreScreen.writeAutoBackup(this, "auto", false); } catch (Exception ignored) { } }, "auto-backup").start();
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        FieldRecords.retain(this,b);
        b.putLong("cabinet", cabinet); b.putLong("node", node); b.putString("page", page); b.putString("section", section);
        b.putString("device", device); b.putString("filter", wireFilter); b.putString("nfilter", nodeWireFilter);
        links.save(b);
        b.putBundle("internalConnections", internalConnections.save());
        b.putInt("endpointGroup", endpointGroup);
        b.putString("search", wireSearch); b.putBoolean("byCable", byCable); b.putLong("highlight", highlightWire); b.putInt("wireShow",wireShow);
        b.putString("pinSearch",pinSearch);
        b.putInt("stage",stage); b.putBoolean("hideCompleted",hideCompleted); b.putString("otherFilter",otherFilter); b.putString("partFilter",partFilter); b.putBoolean("sectionAuto",sectionAuto);
        if(scroller!=null)b.putInt("scrollY",scroller.getScrollY());
        ScreenHistory.save(this,b);
        printSelection.save(b);
        b.putBoolean("printPickedOnly",printPickedOnly); b.putInt("printShown",printShown);
        b.putString("savedCabinet",shownCabinetIdentity);
        b.putStringArrayList("picked", new ArrayList<>(picked)); b.putBoolean("picking", picking); b.putLong("pickedCabinet", pickedCabinet); b.putLong("printJob", printJob); b.putString("printSearch", printSearch);
        if (undoLabel != null) {
            b.putLong("undoId", undoId);
            b.putString("undoKey",undoKey);
            b.putLong("returnTo", WireByWireScreen.returnTo);
        }
        b.putString("wireScope", wireScope); b.putLong("wireCurrent", wireCurrent); b.putBoolean("wireOpen", wireOpen); b.putString("wireQuery", wireQuery); b.putBoolean("wireProblems", wireProblems);
        b.putString("model3dSelection", model3dSelection);
        b.putString("model3dPos", model3dPos); b.putString("model3dNode", model3dNode); b.putBoolean("model3dLabel", model3dLabel);
        view3d.save(b);
        b.putString("unpackError", unpackError);
        b.putInt("schemeSheet", schemeSheet); b.putString("schemeFocus", schemeFocus); b.putString("harnessName", harnessName);
        b.putString("treeSearch", treeSearch); b.putString("mapSearch", mapSearch); b.putBoolean("mapShowAll", mapShowAll);
        b.putStringArrayList("expanded", new ArrayList<>(expanded)); b.putString("equipmentSearch", EquipmentScreen.search); b.putString("montageSearch", MontageScreen.search);
        b.putBoolean("mapEdit", mapEdit); b.putString("mapSelected", mapSelected); b.putString("mapFilter", mapFilter); b.putString("mapPanel", mapPanel);
        b.putString("docForm", docForm); b.putString("docScope", docScope); b.putInt("docPage", docPage); b.putString("docObject", docObject); b.putString("issueFilter", issueFilter);
        b.putString("photoKey",photoKey);
        b.putLong("verifyWire", verifyWire); b.putLong("photoForField", photoForField); b.putLong("photoForReport", photoForReport); b.putLong("photoFor", photoFor); b.putString("fieldFilter", fieldFilter); b.putString("issueSearch", issueSearch); b.putInt("issuePages", issuePages);
        if (serialEditor!=null) serialEditor.saveState(b);
        if (correction!=null) correction.save(b);
        b.putString("inkList",inkList); b.putInt("inkOffset",inkOffset);
        if (inspectionDraft!=null) inspectionDraft.save(b,true);
        if (remarkEditor!=null) remarkEditor.saveState(b,true);
        if (inkEditor!=null) inkEditor.saveState(b);
        printForm.save(b);
        if (markerEditor!=null) markerEditor.saveState(b);
        super.onSaveInstanceState(b);
        exports.save(b);
        if (finder!=null) finder.save(b);
        if (view3d.full && CabinetScreen.PAGE.equals(page)) {
            if (composition!=null && composition.dialog.isShowing()) b.putBundle("composition",composition.save());
            else if (savedComposition!=null) b.putBundle("composition",savedComposition);
        }
    }

    /** The USB permission dialog is a separate system screen: refresh descriptors when it closes. */
    private static java.lang.ref.WeakReference<MainActivity> foreground = new java.lang.ref.WeakReference<>(null);
    static MainActivity activeOwner() {
        MainActivity a=foreground.get();
        return a==null || a.isFinishing() || a.isDestroyed() ? null : a;
    }
    @Override protected void onResume() {
        super.onResume();
        foreground=new java.lang.ref.WeakReference<>(this);
        if (root != null && ("usb".equals(page) || "printJob".equals(page) || (waitingForCabinetModel && !CabinetScreen.unpacking()))) render();
        if (model3d != null) model3d.resume();
    }

    @Override protected void onPause() { CabinetScreen.stopAnimation(this); if (foreground.get()==this) foreground.clear(); if (model3d != null) model3d.pause(); if (!view3d.card) view3d.store(Theme.prefs(this)); super.onPause(); }

    @Override protected void onDestroy() {
        if (serialEditor!=null) serialEditor.close();
        if (inspectionDraft!=null) inspectionDraft.close();
        if (remarkEditor!=null) remarkEditor.close();
        if (inkEditor!=null) inkEditor.close();
        if (markerEditor!=null) markerEditor.close();
        if (noteViewer!=null) noteViewer.dismiss();
        if (correction!=null) correction.close();
        if (restoreDialog!=null) { restoreDialog.setOnDismissListener(null); restoreDialog.dismiss(); }
        if (finder!=null) finder.close();
        if (pendingSearch!=null) handler.removeCallbacks(pendingSearch);
        if (composition!=null) {
            composition.dialog.setOnDismissListener(null);
            composition.dialog.dismiss();
            composition=null;
        }
        FieldRecords.dismiss(this); OwnerFileJob.detach(this); unregisterReceiver(usbGrant); UdxScreen.release(this); super.onDestroy(); }

    @Override public void onBackPressed() {
        if (db == null || !back()) super.onBackPressed(); // no base: only the message of a newer base is on screen
    }

    /** @return false when already on the home screen. */
    boolean back() {
        if (view3d.full) { CabinetScreen.exitFull(this); return true; }
        if ("map".equals(page) && !mapEdit && navigation.isEmpty() && CabinetLinks.available(this) && links.back(this)) return true;
        if (!navigation.isEmpty()) {
            Place previous = navigation.remove(navigation.size() - 1);
            page = previous.page; node = previous.node; device = previous.device; section = previous.section; stage = previous.stage;
            if (previous.model!=null) {
                view3d.restore(previous.model);
                model3dSelection=previous.model.getString("selectedModel","");
                model3dPos=previous.model.getString("selectedPart","");
                model3dNode=previous.model.getString("selectedMesh","");
                view3d.reframe=true;
            }
            otherFilter=previous.other; pinSearch=previous.pinSearch;
            nodeWireFilter=previous.filter;
            if (CabinetLinks.CONTACT.equals(page) || "nodes".equals(page) || "device".equals(page)) {
                if (CabinetLinks.CONTACT.equals(page)) links.contact=previous.contact;
                highlightWire=previous.highlight;
                highlightPending=highlightWire>=0;
                wireShow=previous.limit;
                hideCompleted=previous.hidden;
                render();
                return true;
            }
        } else if ("device".equals(page)) { page = "nodes"; node = -1; }
        else if ("stage".equals(page)) {page="nodes";node=-1;stage=0;}
        else if ("nodes".equals(page) && node >= 0) {
            ContentValues cv = db.one("assemblies", node);
            Long parent = cv == null ? null : cv.getAsLong("parent_id");
            node = parent == null ? -1 : parent;
            if(stage>0){node=-1;page="stage";}
            section = "parts";
        } else if ("printJob".equals(page) || "printSelect".equals(page)) { page = "print"; }
        // Tab destinations return to the cabinet's «Главная» first, like any Android tab bar.
        else if (cabinet >= 0 && !"desk".equals(page)) { page = "desk"; node = -1; stage = 0; }
        else if (cabinet >= 0) { page = "home"; cabinet = -1; node = -1; }
        else if (!"home".equals(page)) { page = "home"; }
        else return false;
        highlightWire = -1; highlightPending = false;
        wireShow = PAGE;
        render();
        if (CabinetScreen.PAGE.equals(page)) CabinetScreen.revealSelection(this);
        return true;
    }

    // ================================================================ view helpers

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    GradientDrawable shape(int color, int radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g; }
    /** Ripple pressed-state over any background, bounded by a rounded mask. */
    android.graphics.drawable.Drawable press(android.graphics.drawable.Drawable content, int radius) {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.dark ? 0x33FFFFFF : 0x22000000), content, shape(0xFFFFFFFF, radius));
    }
    GradientDrawable outlined(int color, int stroke, int radius) { GradientDrawable g = shape(color, radius); g.setStroke(Math.max(1, dp(1)), stroke); return g; }
    /** Fill with a 1dp line on one edge (Gravity.TOP / BOTTOM / END): header, tab bar and side panes. */
    android.graphics.drawable.Drawable edged(int fill, int edge) {
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                new android.graphics.drawable.ColorDrawable(Theme.LINE), new android.graphics.drawable.ColorDrawable(fill)});
        int one = Math.max(1, dp(1));
        l.setLayerInset(1, 0, edge == Gravity.TOP ? one : 0, edge == Gravity.END ? one : 0, edge == Gravity.BOTTOM ? one : 0);
        return l;
    }
    /** Window background: the plain page tone of the prototype, no bitmaps. */
    static android.graphics.drawable.Drawable backdrop() { return new android.graphics.drawable.ColorDrawable(Theme.BG); }
    TextView text(String v, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(v); t.setTextSize(size); t.setTextColor(color);
        t.setTypeface(bold ? Theme.semibold : Theme.sans);
        // tabular figures: counters, pins and percentages line up in columns
        t.setFontFeatureSettings("tnum"); t.setLineSpacing(0, 1.1f);
        // a long word at a large font breaks at a syllable with a hyphen, not between any two letters
        t.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL);
        return t;
    }
    /** Codes, pins and counters in Plex Mono (prototype .mono). */
    TextView mono(String v, int size, int color) { TextView t = text(v, size, color, false); t.setTypeface(Theme.monoBold); return t; }
    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(-1, -2); }
    LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1f); }
    void space(LinearLayout p, int h) { View v = new View(this); p.addView(v, new LinearLayout.LayoutParams(1, dp(h))); }
    LinearLayout card(LinearLayout p) {
        LinearLayout l = col(); l.setPadding(dp(14), dp(14), dp(14), dp(14)); l.setBackground(outlined(CARD, Theme.LINE, 14)); l.setForeground(press(null, 14));
        LinearLayout.LayoutParams prm = lp(); prm.bottomMargin = dp(10); p.addView(l, prm); return l;
    }
    TextView label(LinearLayout p, String s) { TextView t = text(s, 13, SUB, false); p.addView(t); return t; }
    void title(LinearLayout p, String s) {
        TextView t = text(s, 22, INK, true); t.setTypeface(Theme.bold); t.setLetterSpacing(-0.01f); t.setPadding(0, dp(2), 0, dp(8)); p.addView(t);
    }
    /** Section eyebrow (prototype .eyebrow): small spaced capitals above a group. */
    void caption(LinearLayout p, String s) {
        // the caption runs on as a long hairline to the edge, like the body lines of a train
        space(p, 10); TextView t = text(s.toUpperCase(Locale.ROOT), 12, SUB, true); t.setLetterSpacing(narrowText() ? 0.02f : 0.08f);
        LinearLayout r = row(); r.addView(t); View rule = new View(this); rule.setBackgroundColor(Theme.LINE);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, Math.max(1, dp(1)), 1f); rp.leftMargin = dp(10); r.addView(rule, rp);
        p.addView(r, lp()); space(p, 8);
    }
    TextView badge(String s, int fg, int bg) {
        TextView t = text(s, 11, fg, true); t.setPadding(dp(8), dp(3), dp(8), dp(3)); t.setBackground(shape(bg, 12)); return t;
    }
    void addBadge(LinearLayout r, TextView b) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.leftMargin = dp(5); r.addView(b, p); }
    /** Badges in a wrapping row ({@link Flow}): a gap after each, rows apart. */
    void addBadge(Flow r, TextView b) { android.view.ViewGroup.MarginLayoutParams p = new android.view.ViewGroup.MarginLayoutParams(-2, -2); p.rightMargin = dp(5); p.topMargin = dp(4); r.addView(b, p); }
    /** Pressed controls sink a little (prototype :active scale .97); ViewPropertyAnimator follows the system animation scale. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    static void tactile(View v) {
        v.setOnTouchListener((x, e) -> {
            int act = e.getActionMasked();
            if (act == android.view.MotionEvent.ACTION_DOWN) x.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
            else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) x.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
            return false; // the click itself still goes through performClick
        });
    }
    /** A fresh mark settles with a short overshoot (prototype .checkpop, 0.45 s). */
    static void pop(View v) {
        v.setScaleX(0.92f); v.setScaleY(0.92f);
        v.animate().scaleX(1f).scaleY(1f).setInterpolator(new android.view.animation.OvershootInterpolator(4f)).setDuration(450).start();
    }
    /** Primary: signal red, 56dp, the one main action of a screen. Secondary: raised graphite, 48dp. Gloves mode scales both (64 / 55dp). */
    Button button(String s, Runnable onClick, boolean primary) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTypeface(Theme.semibold); b.setFontFeatureSettings("tnum");
        b.setTextSize(primary ? 16 : 15); int h = dp(primary ? (MoreScreen.gloves(this) ? 64 : 56) : 48); b.setMinHeight(h); b.setMinimumHeight(h);
        b.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL);
        b.setMinWidth(0); b.setMinimumWidth(0);
        int inset = dp(narrowText() ? 8 : 14);
        b.setPadding(inset, dp(6), inset, dp(6));
        b.setTextColor(primary ? Theme.ACCENT_INK : INK); b.setBackground(primary ? nose() : press(outlined(ACCENT_BG, Theme.LINE, 14), 14));
        b.setStateListAnimator(null); tactile(b);
        b.setOnClickListener(v -> onClick.run()); return b;
    }
    /** Main action background: a plain signal-red plate, no decoration (ISA-101). */
    android.graphics.drawable.Drawable nose() {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), shape(SIGNAL, 14), null);
    }
    /** Done/not-done is told by the mark icon and the label, color only repeats it. */
    Button toggle(String s, boolean done, Runnable onClick) { return toggle(s, done, onClick, R.drawable.ic_box, R.drawable.ic_box_on); }
    /** The text keeps ✓/○ (TalkBack, tests); on screen the glyph is drawn as a Tabler icon: a box / a box with a check, a plug apart / joined. */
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
    /** A vector icon in place of one character, centred on the text line (ImageSpan.ALIGN_CENTER needs API 29). */
    android.text.style.ReplacementSpan iconSpan(int icon, int color, int sizeDp) {
        android.graphics.drawable.Drawable d = getDrawable(icon).mutate(); d.setTint(color); int px = dp(sizeDp); d.setBounds(0, 0, px, px);
        return new android.text.style.ReplacementSpan() {
            @Override public int getSize(android.graphics.Paint p, CharSequence t, int start, int end, android.graphics.Paint.FontMetricsInt fm) { return px; }
            @Override public void draw(android.graphics.Canvas c, CharSequence t, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint p) {
                c.save(); c.translate(x, top + (bottom - top - px) / 2f); d.draw(c); c.restore();
            }
        };
    }
    /**
     * A button in a box of fixed size (a row of equal buttons, a mark column): its words shrink to fit the box down to
     * 11sp instead of running out of the frame — narrow phones, gloves mode (owner 25.10.2026).
     */
    static <T extends TextView> T fit(T b) {
        int sp = Math.round(b.getTextSize() / b.getResources().getDisplayMetrics().scaledDensity);
        // nothing to shrink at 11sp or less (the platform refuses a range whose ends are equal)
        if (sp > 11) b.setAutoSizeTextTypeUniformWithConfiguration(11, sp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        return b;
    }
    void btn(LinearLayout p, String s, Runnable r, boolean primary) { LinearLayout.LayoutParams prm = lp(); prm.topMargin = dp(8); p.addView(button(s, r, primary), prm); }
    // half gaps on both sides keep a row of buttons symmetric to the card edges
    void rowButton(LinearLayout p, Button b) { LinearLayout.LayoutParams prm = new LinearLayout.LayoutParams(0, -1, 1f); prm.leftMargin = dp(4); prm.rightMargin = dp(4); p.addView(b, prm); }
    void rowButton(LinearLayout p, String s, Runnable r, boolean primary) { rowButton(p, button(s, r, primary)); }
    /** List row (prototype .list-item): title, optional grey second line and a chevron; still a Button for TalkBack and tests. */
    Button item(LinearLayout p, String title, String sub, Runnable r) { return item(p, 0, title, sub, r); }
    /** {@code icon}: a Tabler glyph in a small steel plate before the title (menu rows); 0 = none. */
    Button item(LinearLayout p, int icon, String title, String sub, Runnable r) {
        Button b = button(title, r, false);
        if (sub != null && !sub.isEmpty()) {
            android.text.SpannableString t = new android.text.SpannableString(title + "\n" + sub);
            t.setSpan(new android.text.style.ForegroundColorSpan(SUB), title.length(), t.length(), 0);
            // 13 sp, not 13 dp: the line under the title follows the system font size like every other text
            t.setSpan(new android.text.style.AbsoluteSizeSpan(Math.round(android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP,13,getResources().getDisplayMetrics()))), title.length(), t.length(), 0);
            // regular weight under the semibold title (TypefaceSpan(Typeface) needs API 28, minSdk is 26)
            t.setSpan(new android.text.style.MetricAffectingSpan() {
                @Override public void updateMeasureState(android.text.TextPaint paint) { paint.setTypeface(Theme.sans); }
                @Override public void updateDrawState(android.text.TextPaint paint) { paint.setTypeface(Theme.sans); }
            }, title.length(), t.length(), 0);
            b.setText(t);
        }
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START); b.setPadding(dp(14), dp(10), dp(10), dp(10));
        android.graphics.drawable.Drawable chevron = getDrawable(R.drawable.ic_chevron).mutate(); chevron.setTint(Theme.HINT);
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(icon == 0 || narrowText() ? null : plate(icon), null, chevron, null);
        b.setCompoundDrawablePadding(dp(narrowText() ? 6 : 12));
        b.setBackground(press(outlined(CARD, Theme.LINE, 14), 14));
        LinearLayout.LayoutParams prm = lp(); prm.topMargin = dp(8); p.addView(b, prm); return b;
    }
    /** A Tabler glyph in one colour (tab bar, undo strip, compound drawables). */
    android.graphics.drawable.Drawable tint(int icon, int color) { android.graphics.drawable.Drawable d = getDrawable(icon).mutate(); d.setTint(color); return d; }
    /** A Tabler glyph centred in a 40dp plate with a hairline edge: menu rows and tiles. */
    android.graphics.drawable.Drawable plate(int icon) {
        android.graphics.drawable.Drawable g = getDrawable(icon).mutate(); g.setTint(Theme.STEEL);
        GradientDrawable box = outlined(ACCENT_BG, Theme.LINE, 11); box.setSize(dp(40), dp(40));
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{box, g});
        l.setLayerSize(1, dp(22), dp(22)); l.setLayerGravity(1, Gravity.CENTER);
        return l;
    }
    /**
     * Count tile (prototype .tile): a big number over what it counts, a chevron that says it opens; two per row.
     * Work left shows a stripe in {@code todo} (steel: the fitter's work, WARN: to check); nothing left is a green ✓ 0.
     * {@code icon}: Tabler glyph in a plate over the number, 0 = none.
     */
    LinearLayout tile(LinearLayout row, int icon, String number, String what, int todo, Runnable r) {
        boolean clear = "0".equals(number);
        LinearLayout t = col(); t.setPadding(dp(16), dp(12), dp(10), dp(12)); t.setMinimumHeight(dp(88));
        android.graphics.drawable.LayerDrawable plate = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                outlined(CARD, Theme.LINE, 14), shape(clear ? OK : todo, 2)});
        plate.setLayerGravity(1, Gravity.START | Gravity.FILL_VERTICAL); plate.setLayerWidth(1, dp(4)); plate.setLayerInset(1, dp(1), dp(14), 0, dp(14));
        t.setBackground(press(plate, 14));
        if (icon != 0) { View pl = new View(this); pl.setBackground(plate(icon)); LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(40), dp(40)); pp.bottomMargin = dp(8); t.addView(pl, pp); }
        LinearLayout head = row();
        TextView n = text(clear ? "✓ 0" : number, 26, clear ? OK : INK, true);
        n.setTypeface(clear ? android.graphics.Typeface.DEFAULT_BOLD : Theme.bold); // Plex draws ✓ like a root sign
        head.addView(n, weight());
        android.widget.ImageView go = new android.widget.ImageView(this); go.setImageResource(R.drawable.ic_chevron); go.setColorFilter(Theme.HINT); head.addView(go);
        t.addView(head, lp()); t.addView(text(what, 14, SUB, false));
        t.setOnClickListener(v -> r.run()); t.setContentDescription(number + " " + what + (clear ? ", none remaining" : "")); tactile(t);
        LinearLayout.LayoutParams prm;
        if (narrowText()) {
            row.setOrientation(LinearLayout.VERTICAL);
            prm = lp();
            if (row.getChildCount() != 0) prm.topMargin = dp(8);
        } else {
            prm = new LinearLayout.LayoutParams(0, -1, 1f);
            if (row.getChildCount() != 0) prm.leftMargin = dp(8);
        }
        row.addView(t, prm); return t;
    }
    View bar(int done, int total, int color) {
        LinearLayout l = row(); l.setBackground(shape(LINE, 4));
        float f = total <= 0 ? 0 : Math.min(1f, (float) done / total);
        View fill = new View(this); fill.setBackground(shape(color, 4));
        l.addView(fill, new LinearLayout.LayoutParams(0, dp(8), f));
        l.addView(new View(this), new LinearLayout.LayoutParams(0, dp(8), 1f - f));
        // a new screen fills its progress from the left once (prototype .progress, 0.8 s)
        return l;
    }
    void stat(LinearLayout p, String name, int done, int total, String extra) {
        LinearLayout r = row();
        boolean full = total > 0 && done >= total;
        r.addView(text(name, 15, INK, false), weight());
        // counters in Plex Sans with tabular figures; Mono stays for codes and markers
        r.addView(text(done + " / " + total + (extra.isEmpty() ? "" : "  " + extra), 15, full ? OK : INK, true));
        p.addView(r); space(p, 6); p.addView(bar(done, total, full ? OK : ACCENT), lp()); space(p, 10);
    }
    /** Filter pills (prototype .chip): steel when chosen, outlined surface otherwise. */
    HorizontalScrollView chips(String[][] options, String active, java.util.function.Consumer<String> onPick) {
        HorizontalScrollView h = new HorizontalScrollView(this); h.setHorizontalScrollBarEnabled(false);
        // Faded edge tells that more chips scroll in, instead of looking clipped (large mode, narrow phones).
        h.setHorizontalFadingEdgeEnabled(true); h.setFadingEdgeLength(dp(28));
        LinearLayout r = row();
        Button[] picked = new Button[1];
        for (String[] o : options) {
            boolean on = o[0].equals(active);
            Button b = button(o[1], () -> onPick.accept(o[0]), false);
            if (on) picked[0] = b;
            int min=dp(MoreScreen.gloves(this)?56:48);
            b.setMinWidth(min); b.setMinimumWidth(min);
            b.setMinHeight(min); b.setMinimumHeight(min);
            b.setSelected(on);
            b.setTextSize(14); b.setTypeface(on ? Theme.semibold : Theme.medium); b.setPadding(dp(16), 0, dp(16), 0);
            b.setTextColor(on ? Theme.ON_STEEL : SUB); b.setBackground(press(on ? shape(Theme.STEEL, 22) : outlined(CARD, Theme.LINE, 22), 22));
            LinearLayout.LayoutParams prm = new LinearLayout.LayoutParams(-2, -2); prm.rightMargin = dp(8); r.addView(b, prm);
        }
        h.addView(r);
        // the strip is rebuilt on every tab change: keep the chosen chip in sight instead of jumping back to the first (Codex audit, phone)
        if (picked[0] != null) h.post(() -> h.scrollTo(Math.max(0, picked[0].getLeft() - dp(24)), 0));
        return h;
    }
    EditText field(LinearLayout parent, String caption, String value, boolean numeric, boolean multi) {
        label(parent, caption); space(parent, 4);
        EditText f = new EditText(this); f.setText(value); f.setSingleLine(!multi); f.setTextSize(16); f.setTextColor(INK); f.setHintTextColor(Theme.HINT);
        f.setTypeface(Theme.sans); f.setBackground(outlined(CARD, Theme.LINE, 12)); f.setPadding(dp(12), dp(10), dp(12), dp(10)); f.setMinHeight(dp(48));
        if (numeric) f.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        else if (multi) { f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE); f.setMinLines(2); }
        else f.setInputType(InputType.TYPE_CLASS_TEXT);
        parent.addView(f, lp()); space(parent, 10); return f;
    }
    LinearLayout form() { LinearLayout l = col(); l.setPadding(dp(20), dp(10), dp(20), dp(4)); return l; }
    ScrollView scroll(View v) { ScrollView s = new ScrollView(this); s.addView(v); return s; }
    static String str(EditText f) { return f.getText().toString().trim(); }
    static String s(ContentValues v, String k) { return Db.s(v, k); }
    static String fmt(double v) { return Db.fmt(v); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    void alert(String title, String msg) { sheet(new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null)); }
    void confirm(String title, String msg, String yes, Runnable action) {
        sheet(new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setNegativeButton("Cancel", null).setPositiveButton(yes, (d, w) -> action.run()));
    }
    /** Secondary actions of one group in a bottom sheet: the screen keeps one row, the sheet keeps every function. */
    void choose(String title, List<String> names, List<Runnable> actions) {
        sheet(new AlertDialog.Builder(this).setTitle(title).setItems(names.toArray(new String[0]), (d, i) -> actions.get(i).run()).setNegativeButton("Close", null));
    }
    /**
     * Shows a dialog as the prototype's bottom sheet: on a phone it slides up from the edge with a grab handle,
     * on a tablet it stays a centred card of at most 520dp. The positive action becomes the red main button.
     */
    AlertDialog sheet(AlertDialog.Builder builder) { return sheet(builder.create()); }
    /** The same for a dialog already created (its own OnShowListener, a positive button that validates first). */
    AlertDialog sheet(AlertDialog d) {
        android.view.Window w = d.getWindow();
        boolean phone = !tablet();
        if (w != null && phone) {
            float r = dp(22);
            // glass: translucent sheet with a light edge; the screen behind is blurred where the system allows it
            GradientDrawable bg = new GradientDrawable(); bg.setColor(Theme.GLASS); bg.setStroke(Math.max(1, dp(1)), Theme.GLASS_EDGE); bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            android.graphics.drawable.LayerDrawable sheet = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, shape(Theme.LINE, 3)});
            sheet.setLayerGravity(1, Gravity.TOP | Gravity.CENTER_HORIZONTAL); sheet.setLayerSize(1, dp(40), dp(5)); sheet.setLayerInsetTop(1, dp(10));
            w.setBackgroundDrawable(sheet); w.setGravity(Gravity.BOTTOM); w.setWindowAnimations(R.style.SheetMotion);
        }
        if (w != null) {
            // Let the form scroll above the keyboard. Panning hides Save and Cancel after rotation.
            int mode = w.getAttributes().softInputMode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST;
            w.setSoftInputMode(mode | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            blurBehind(w);
        }
        d.show();
        if (w != null) w.setLayout(phone ? -1 : Math.min(dp(520), getResources().getDisplayMetrics().widthPixels), -2);
        // the sheet title carries the hierarchy: SemiBold 20sp instead of the stock regular weight
        @android.annotation.SuppressLint("DiscouragedApi") int titleId = getResources().getIdentifier("alertTitle", "id", "android");
        TextView heading = titleId == 0 ? null : d.findViewById(titleId);
        if (heading != null) { heading.setTypeface(Theme.semibold); heading.setTextSize(20); }
        Button yes = d.getButton(AlertDialog.BUTTON_POSITIVE);
        if (yes != null && yes.getVisibility() == View.VISIBLE) {
            yes.setTextColor(Theme.ACCENT_INK); yes.setBackground(nose()); yes.setPadding(dp(20), 0, dp(20), 0);
        }
        for (int k : new int[]{AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) { Button b = d.getButton(k); if (b != null) b.setTextColor(SUB); }
        return d;
    }

    /** Android 12+: the screen behind a dialog is blurred (cross-window blur); elsewhere the usual dim stays. */
    void blurBehind(android.view.Window w) {
        if (android.os.Build.VERSION.SDK_INT < 31 || !((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).isCrossWindowBlurEnabled()) return;
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND); w.getAttributes().setBlurBehindRadius(dp(18));
    }

    /** The next change inside {@code v}'s list (a row opens, a branch unfolds) moves in 200 ms instead of jumping. */
    void smooth(View v) {
        View list = v.getParent() instanceof android.view.ViewGroup ? (View) v.getParent() : v;
        if (motion() && list instanceof android.view.ViewGroup)
            android.transition.TransitionManager.beginDelayedTransition((android.view.ViewGroup) list, new android.transition.AutoTransition().setDuration(200));
    }

    /**
     * A tablet by its smallest side (Redmi Pad 2 Pro: ≥ 800dp), not by the current width: a phone turned sideways stays a
     * phone — no side pane, no rail (audit 25.10.2026).
     */
    boolean tablet() { return getResources().getConfiguration().smallestScreenWidthDp >= 600; }
    /** The side rail of tabs: a tablet held wide. */
    int windowDp(boolean width) {
        android.content.res.Configuration c = getResources().getConfiguration();
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        // Keep density overrides (gloves) and the current multi-window bounds in agreement.
        int dp = width ? c.screenWidthDp : c.screenHeightDp;
        int available = Math.round((width ? dm.widthPixels : dm.heightPixels) / dm.density);
        return dp > 0 ? Math.min(dp, available) : available;
    }
    boolean shortWindow() { return windowDp(false) < 450; }
    boolean narrowText() { return windowDp(true) < 310 * getResources().getConfiguration().fontScale; }
    boolean rail() { return tablet() && windowDp(true) >= 840 && !shortWindow(); }
    boolean landscapeTabs() { return shortWindow() && windowDp(true) >= 520; }
    int railWidth() {
        float font = getResources().getConfiguration().fontScale;
        if (landscapeTabs()) return Math.max(86, Math.round(62 * font));
        return rail() ? Math.min(276, 200 + Math.max(0, Math.round(124 * (font - 1)))) : 0;
    }
    int indexWidth() {
        float font=getResources().getConfiguration().fontScale;
        return Math.max(240,Math.min(380,Math.round(188*font)));
    }

    boolean indexPane() {
        if (UdxScreen.SECTION.equals(section) && ("nodes".equals(page) || "device".equals(page))) return false;
        return tablet() && cabinet >= 0 && !shortWindow() && windowDp(true) - railWidth() - indexWidth() >= 460
                && (("nodes".equals(page) && node >= 0) || "device".equals(page) || "stage".equals(page));
    }
    int bodyWidth() { return windowDp(true) - railWidth() - (indexPane() ? indexWidth() : 0); }

    /** Let short notices and model controls wrap, with a bound on how much of the screen they can cover. */
    ScrollView bounded(View body, int maxDp) {
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.min(dp(maxDp), MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED
                        ? Integer.MAX_VALUE : MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(body);
        return scroll;
    }

    /** False when the system setting «remove animations» (animator duration scale 0) is on. */
    static boolean motion() { return android.animation.ValueAnimator.areAnimatorsEnabled(); }

    /**
     * Confirms a finished operation (remark saved, marking sent, connector done): a glass card with the Lottie ring and
     * check in the OK colour, gone after 1.4 s. With animations off the finished check is shown at once.
     */
    void done(String title, String sub) {
        android.app.Dialog d = new android.app.Dialog(this);
        LinearLayout c = col(); c.setGravity(Gravity.CENTER_HORIZONTAL); c.setPadding(dp(20), dp(18), dp(20), dp(16));
        GradientDrawable glass = shape(Theme.GLASS, 22); glass.setStroke(Math.max(1, dp(1)), Theme.GLASS_EDGE); c.setBackground(glass);
        android.widget.ImageView check = new android.widget.ImageView(this);
        com.airbnb.lottie.LottieResult<com.airbnb.lottie.LottieComposition> r = com.airbnb.lottie.LottieCompositionFactory.fromRawResSync(this, R.raw.done);
        if (r.getValue() != null) {
            com.airbnb.lottie.LottieDrawable l = new com.airbnb.lottie.LottieDrawable();
            l.setComposition(r.getValue());
            l.addValueCallback(new com.airbnb.lottie.model.KeyPath("**"), com.airbnb.lottie.LottieProperty.STROKE_COLOR, new com.airbnb.lottie.value.LottieValueCallback<>(OK));
            l.addValueCallback(new com.airbnb.lottie.model.KeyPath("**"), com.airbnb.lottie.LottieProperty.COLOR, new com.airbnb.lottie.value.LottieValueCallback<>(OK));
            check.setImageDrawable(l);
            if (motion()) l.playAnimation(); else l.setProgress(1f);
        }
        c.addView(check, new LinearLayout.LayoutParams(dp(84), dp(84)));
        TextView t = text(title, 16, INK, true); t.setGravity(Gravity.CENTER); c.addView(t);
        if (sub != null && !sub.isEmpty()) { TextView s2 = text(sub, 13, SUB, false); s2.setGravity(Gravity.CENTER); c.addView(s2); }
        c.setContentDescription(title + (sub == null ? "" : ". " + sub));
        d.setContentView(c);
        android.view.Window w = d.getWindow();
        if (w != null) { w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0)); w.setDimAmount(0.25f); blurBehind(w); }
        d.show();
        if (w != null) w.setLayout(dp(240), -2);
        handler.postDelayed(() -> { if (d.isShowing() && !isFinishing()) d.dismiss(); }, 1400);
    }

    // ================================================================ screen

    String scrollKey() {
        String key=page+"/"+cabinet+"/"+node+"/"+section+"/"+device+"/"+deviceList;
        if ("stage".equals(page)) return key+"/"+stage;
        if ("wire".equals(page)) return key+"/"+wireScope;
        if (("map".equals(page) || CabinetLinks.CONTACT.equals(page)) && cabinet>=0 && CabinetLinks.available(this)) {
            links.bind(db.one("cabinets",cabinet));
            if (CabinetLinks.CONTACT.equals(page)) return key+"/"+links.contact;
            return key+"/"+links.placement+"/"+links.point+"/"+links.peer;
        }
        return key;
    }

    String shownCabinetIdentity;
    void render() {
        CabinetScreen.stopAnimation(this);
        contactVersion++;
        if (!"printJob".equals(page)) printForm.begin(-1);
        long started = android.os.SystemClock.uptimeMillis();
        db.beginWorkSnapshot(cabinet);
        try {
        shownCabinetIdentity=cabinet<0?null:DisplayedMark.cabinetId(db.one("cabinets",cabinet));
        if (scroller != null) scrollMemory.put((String) scroller.getTag(), scroller.getScrollY());
        passportWires = null; equipNames = null; wireFlags = null; operationsLabel = null; displayedWires = null; displayedAttachments = null; model3dShown = false; waitingForCabinetModel = false;
        if (pendingSearch != null) handler.removeCallbacks(pendingSearch);
        root = col(); root.setBackground(backdrop()); root.setFitsSystemWindows(true);
        // keeps the search field from grabbing focus (and the keyboard) on every screen change
        root.setFocusableInTouchMode(true);
        setContentView(root);
        if (view3d.full && CabinetScreen.PAGE.equals(page)) { CabinetScreen.renderFull(this); return; }
        renderHeader();

        scroller = new ScrollView(this); scroller.setTag(scrollKey());
        content = col(); content.setPadding(dp(16), dp(14), dp(16), dp(28)); scroller.addView(content);
        boolean pane = indexPane();
        if (pane) {
            LinearLayout panes=row(); ScrollView index=new ScrollView(this); LinearLayout objects=col(); objects.setPadding(dp(12),dp(12),dp(12),dp(12)); index.addView(objects); index.setBackground(edged(BAR, Gravity.END));
            // the stages first: the fitter works by them; the one open now stands out in steel (audit 25.10.2026)
            CabinetProfile prof=CabinetWork.route(db,cabinet);
            if(prof!=null) {
                title(objects,"Assembly stages");
                for(int i=1;i<=prof.stages.size();i++){final int selected=i;
                    Button b=button(DeskScreen.stageTitle(this,i),()->MontageScreen.openStage(this, selected),false);
                    if("stage".equals(page)&&stage==i){b.setTextColor(Theme.ON_STEEL);b.setBackground(press(shape(Theme.STEEL,14),14));b.setContentDescription(DeskScreen.stageTitle(this,i)+", open");}
                    LinearLayout.LayoutParams sp=lp();sp.topMargin=dp(8);objects.addView(b,sp);}
                title(objects,"Cabinet parts");
            } else title(objects,"Cabinet parts");
            TreeScreen.index(this, objects);
            panes.addView(index,new LinearLayout.LayoutParams(dp(indexWidth()),-1));panes.addView(scroller,new LinearLayout.LayoutParams(0,-1,1));root.addView(panes,new LinearLayout.LayoutParams(-1,0,1));
        } else root.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
        // a long list or the wire-by-wire card on a tablet: a readable column of at most 640dp in the middle
        if (tablet() && !("device".equals(page) && UdxScreen.SECTION.equals(section)) && java.util.Arrays.asList("wire", "wires", "device", "equipment", InternalConnectionsScreen.PAGE, "remaining", "journal").contains(page)) {
            // the wire card on a landscape tablet is wider: «Откуда» and «Куда» stand side by side
            int column = "wire".equals(page) && rail() ? 1000 : 640;
            int avail = bodyWidth(), side = Math.max(16, (avail - column) / 2);
            content.setPadding(dp(side), dp(14), dp(side), dp(28));
        }
        if ("settings".equals(page)) MoreScreen.renderSettings(this);
        else if ("help".equals(page)) Info.renderHelp(this);
        else if ("about".equals(page)) Info.renderAbout(this);
        else if ("usb".equals(page)) UsbScreen.render(this);
        else if (CabinetScreen.PAGE.equals(page)) CabinetScreen.render(this);
        else if (cabinet < 0) HomeScreen.renderHome(this);
        else if ("more".equals(page)) MoreScreen.renderMore(this);
        else if ("desk".equals(page)) DeskScreen.render(this);
        else if ("engineering".equals(page)) DeskScreen.renderEngineering(this);
        else if (SchemeScreen.PAGE.equals(page)) SchemeScreen.render(this);
        else if (HarnessScreen.PAGE.equals(page)) HarnessScreen.render(this);
        else if ("verify".equals(page)) VerifyScreen.renderConnector(this);
        else if ("issues".equals(page)) VerifyScreen.renderIssues(this);
        else if ("plugs".equals(page)) VerifyScreen.renderPlugs(this);
        else if ("inspections".equals(page)) VerifyScreen.renderJournal(this);
        else if ("instructions".equals(page)) VerifyScreen.renderInstructions(this);
        else if ("fieldverify".equals(page)) FieldVerifyScreen.render(this);
        else if ("fieldqueue".equals(page)) FieldVerifyScreen.renderQueue(this);
        else if ("route".equals(page)) RouteScreen.render(this);
        else if ("equipment".equals(page)) EquipmentScreen.renderList(this);
        else if (InternalConnectionsScreen.PAGE.equals(page)) InternalConnectionsScreen.render(this);
        else if ("map".equals(page)) MapScreen.render(this);
        else if (CabinetLinks.CONTACT.equals(page)) CabinetLinks.contact(this);
        else if ("docs".equals(page)) DocsScreen.render(this);
        else if (DocsScreen.FORM.equals(page)) DocsScreen.renderForm(this);
        else if ("wire".equals(page)) WireByWireScreen.render(this);
        else if (Acceptance.PAGE.equals(page)) Acceptance.render(this);
        else if ("journal".equals(page)) MontageScreen.renderJournal(this);
        else if ("print".equals(page)) PrintScreen.renderJobs(this);
        else if ("printSelect".equals(page)) PrintScreen.renderSelect(this);
        else if ("printJob".equals(page)) PrintScreen.renderJob(this);
        else if ("wires".equals(page)) WiresScreen.renderWires(this);
        else if ("device".equals(page)) WiresScreen.renderDevice(this);
        else if ("passport".equals(page)) PassportScreen.renderPassport(this);
        else if ("remaining".equals(page)) MontageScreen.renderRemainingList(this);
        else if ("stage".equals(page)) MontageScreen.renderStage(this);
        else if (TreeScreen.PAGE.equals(page)) TreeScreen.render(this);
        else MontageScreen.renderNodes(this);
        root.requestFocus();
        // a new screen: its blocks rise in one after another (system animation scale applies, «remove animations» makes it instant)
        popMark = null;
        if (cabinet >= 0) {
            undoBar = row(); undoBar.setTag("undo");
            LinearLayout.LayoutParams up = lp(); up.setMargins(dp(12), dp(4), dp(12), dp(8)); root.addView(undoBar, up);
            MontageScreen.fillUndo(this); renderBottomNav();
        }
        Integer y = scrollMemory.get(scrollKey());
        ScrollView destination = scroller;
        if (highlightWire<0 && (y!=null && y>0 || pinSearch!=null && !pinSearch.isEmpty()))
                destination.post(()->ContactSearch.restore(this,destination,y==null?0:y));
        } finally {
            if (!model3dShown) UdxScreen.release(this);
            db.endWorkSnapshot();
            // Debug builds only: main-thread cost of building a screen, read with `adb logcat -s render`.
            if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) android.util.Log.d("render", page + " node=" + node + " " + (android.os.SystemClock.uptimeMillis() - started) + " ms");
        }
    }

    /** -1 after Back: the next screen slides in from the left, else from the right (forward). */

    /** The first blocks of a new screen slide in from the side of travel with a 30 ms step; the rest are below the fold anyway. */

    /** The operator can still identify the open connector when its card title scrolls offscreen. */
    private String workingPosition() {
        if (cabinet<0) return "";
        if ("device".equals(page) || "verify".equals(page)) return device==null?"":device;
        if ("nodes".equals(page) && node>=0) {
            ContentValues n=db.one("assemblies",node);
            if (n!=null && Long.valueOf(cabinet).equals(n.getAsLong("cabinet_id")))
                return CabinetWork.panelLabel(s(n,"name"));
        }
        return "";
    }

    /** Header: the graphite window band of the train with the red speed stripe along its lower edge. */
    void renderHeader() {
        boolean compact = shortWindow() || narrowText();
        LinearLayout bar = row();
        if (compact) bar.setPadding(dp(4), dp(2), dp(6), dp(5));
        else bar.setPadding(dp(8), dp(8), dp(12), dp(11));
        bar.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                new android.graphics.drawable.ColorDrawable(Theme.HEAD), new Livery(Livery.STRIPE, SIGNAL, getResources().getDisplayMetrics().density)}));
        if (cabinet >= 0 || !"home".equals(page)) {
            android.widget.ImageButton b = icon(R.drawable.ic_back, "Back", v -> back());
            b.setBackground(press(shape(0, 12), 12)); b.setColorFilter(Theme.HEAD_INK);
            LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(dp(48), dp(48)); pr.rightMargin = dp(6); bar.addView(b, pr);
        } else {
            android.widget.ImageView emblem = new android.widget.ImageView(this);
            emblem.setImageResource(R.drawable.ic_emblem); emblem.setColorFilter(Theme.HEAD_INK); emblem.setContentDescription("Electromontazh emblem");
            LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(dp(44), dp(24)); pr.leftMargin = dp(6); pr.rightMargin = dp(12); bar.addView(emblem, pr);
        }
        LinearLayout captions = col();
        ContentValues c = cabinet >= 0 ? db.one("cabinets", cabinet) : null;
        String name = c == null ? "Electromontazh" : s(c, "name");
        String number = c == null ? "" : s(c, "serial").isEmpty() ? "No serial number" : "Serial " + s(c, "serial");
        String description = c == null ? "Offline assembly workspace"
                : number + (s(c,"variant_code").isEmpty() ? "" : " · "+variant(c))
                        + " · " + Catalog.label(this,c);
        int icons = !tablet() || narrowText() || windowDp(true) < 680 ? 2 : 4;
        int room=dp(Math.max(64,windowDp(true)-(icons+1)*54-36));
        TextView title=text(name,compact?14:16,Theme.HEAD_INK,true);
        title.setContentDescription(name+", "+description);
        title.setTooltipText(name+"\n"+description);
        // Keep the cabinet number in sight. The full title is still available by holding the heading.
        boolean longName=title.getPaint().measureText(name)>room || name.indexOf('\n')>=0;
        if (longName) {
            String type=c==null?"":s(c,"type_code");
            Catalog.Type model=c==null?null:Catalog.type(this,type);
            String compactName=model==null?"":model.designation;
            if (compactName.isEmpty() || title.getPaint().measureText(compactName)>room) compactName=type;
            if (compactName.isEmpty() || title.getPaint().measureText(compactName)>room)
                compactName=c==null?"Assembly":"Cabinet";
            title.setText(compactName);
        }
        String work=workingPosition();
        boolean position=!work.isEmpty() && work.indexOf('\n')<0 &&
                (title.getPaint().measureText(work)<=room || UdxScreen.has(work));
        if (position) {
            title.setText(work);
            title.setContentDescription(work+", "+description);
            title.setTooltipText(work+"\n"+name+"\n"+description);
        }
        queueHeading=null;
        if ("wire".equals(page) || (position && title.getPaint().measureText(work)>room)) {
            android.widget.HorizontalScrollView address=new android.widget.HorizontalScrollView(this);
            address.addView(title);
            captions.addView(address);
            if ("wire".equals(page)) {
                title.setSingleLine(true);
                title.setOnClickListener(v->captions.performClick());
                queueHeading=wire->{
                    String id=wire==null?"Conductors":WiresScreen.designation(wire);
                    title.setText(id);
                    title.setContentDescription(id+", "+description);
                    title.setTooltipText(id+"\n"+name+"\n"+description);
                    captions.setContentDescription(id+", "+name+", "+description+", open cabinet dashboard");
                    address.scrollTo(0,0);
                };
            }
        } else captions.addView(title);
        if (!compact || c!=null) {
            TextView subtitle=text(description,12,Theme.HEAD_SUB,false);
            if (c!=null && (compact || subtitle.getPaint().measureText(description)>room)) subtitle.setText(number);
            if (c!=null && subtitle.getPaint().measureText(number)>room) {
                android.widget.HorizontalScrollView numberBar=new android.widget.HorizontalScrollView(this);
                numberBar.addView(subtitle);
                captions.addView(numberBar);
            } else captions.addView(subtitle);
        }
        bar.addView(captions,weight());
        if (cabinet >= 0 && !"desk".equals(page)) {
            captions.setOnClickListener(v -> { navigation.clear(); page = "desk"; node = -1; stage = 0; render(); });
            captions.setContentDescription((position?work+", ":"")+name+", "+description+", open cabinet dashboard");
        }
        quickModes(bar);
        android.widget.ImageButton menu = icon(R.drawable.ic_more, "Menu", v -> {}); onBand(menu);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(48), dp(48)); mp.leftMargin = dp(6); bar.addView(menu, mp);
        menu.setOnClickListener(v -> MoreScreen.options(this, menu));
        root.addView(bar);
    }

    /**
     * Four sections of the fitter's work; TalkBack reads the full names. The cabinet's main screen («desk», the
     * «Продолжить» button) is not a tab: it opens with the cabinet, on Back from a tab and on a tap on the cabinet name.
     */
    static final String[][] TABS = {{"nodes", "Assembly", "Assembly stages, subassemblies and equipment installation"},
            {"equipment", "Wiring", "Connectors, equipment and conductors"}, {"map", "3D model", "View the cabinet model or 2D layout"}, {"print", "Labeling", "Marker sleeves, passport and print jobs"}};
    /** Tab that owns a page; a screen opened from another one is lit by the tab its trail started from. */
    static String tabOf(String page) {
        if ("device".equals(page) || "stage".equals(page) || "remaining".equals(page) || "journal".equals(page) || TreeScreen.PAGE.equals(page) || "nodes".equals(page)) return "nodes";
        if ("wires".equals(page) || "wire".equals(page) || "equipment".equals(page)
                || InternalConnectionsScreen.PAGE.equals(page)) return "equipment";
        if (marking(page)) return "print";
        if ("map".equals(page) || CabinetScreen.PAGE.equals(page) || CabinetLinks.CONTACT.equals(page)) return "map";
        return "desk";
    }
    /** Pages of the fifth section: marking jobs, document forms and the passport. */
    static boolean marking(String page) { return "print".equals(page) || "printSelect".equals(page) || "printJob".equals(page) || "docs".equals(page) || DocsScreen.FORM.equals(page) || "passport".equals(page); }

    /** Tab glyphs in the order of {@link #TABS} (prototype icons: modules, wire, panel, form). */
    static final int[] TAB_ICONS = {R.drawable.ic_tab_nodes, R.drawable.ic_tab_equipment, R.drawable.ic_tab_map, R.drawable.ic_tab_print};
    /** Tab widths by their words, so «Расключение» and «3D-модель» stay on one line in gloves mode on a phone. */
    static final float[] TAB_WEIGHTS = {0.7f, 1.35f, 1.0f, 1.15f};

    /**
     * Five fixed destinations of a cabinet; the frequent operations stay two taps away. Phone: icon over a narrow label,
     * a red speed-line indicator that slides from the previous tab to the open one. 840dp and wider: a permanent side
     * rail instead (never both), its indicator slides vertically.
     */
    /** Open tab of this screen and of the screen before it (-1: no tab), for the sliding indicator. */
    int openIndex = -1;

    void renderBottomNav() {
        openIndex = -1;
        // the trail starts on the main screen when a stage was opened from it: the tab is the one of the next step
        String trail = navigation.isEmpty() ? page : navigation.get(0).page;
        if ("desk".equals(trail)) trail = navigation.size() > 1 ? navigation.get(1).page : page;
        String current = tabOf(trail);
        boolean landscape = landscapeTabs();
        boolean rail = rail() || landscape;
        boolean shortLabels = landscape || narrowText() || getResources().getConfiguration().fontScale > 1.6f && !rail;
        String[] compactLabels = {"Assembly", "Wiring", "3D", "Labels"};
        LinearLayout tabs = rail ? col() : row();
        if (landscape) { tabs.setPadding(dp(4), 0, dp(4), 0); tabs.setBackground(edged(BAR, Gravity.END)); }
        else if (rail) { tabs.setPadding(dp(10), dp(12), dp(10), dp(12)); tabs.setBackground(edged(BAR, Gravity.END)); }
        else { tabs.setPadding(dp(4), dp(4), dp(4), dp(6)); tabs.setBackground(edged(BAR, Gravity.TOP)); }
        for (int i = 0; i < TABS.length; i++) {
            String[] t = TABS[i];
            boolean on = current.equals(t[0]);
            boolean mapOnly="map".equals(t[0]) && cabinet>=0 && TypeModel.of(db,cabinet)==null;
            Button b=button(mapOnly ? "Diagram" : shortLabels ? compactLabels[i] : t[1],()->openTab(t[0],true),false);
            b.setTextColor(on ? INK : SUB);
            b.setContentDescription((mapOnly ? "Wiring diagram and layout" : t[2])+(on ? ", open" : ""));
            android.graphics.drawable.Drawable glyph = getDrawable(TAB_ICONS[i]).mutate(); glyph.setTint(on ? INK : SUB);
            b.setBackground(press(shape(on && rail ? ACCENT_BG : 0, 12), 12));
            if (on) openIndex = i;
            if (landscape) {
                b.setTypeface(Theme.condensed); b.setTextSize(13); b.setPadding(dp(2), 0, dp(2), 0);
                b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
                tabs.addView(b, lp());
                continue;
            }
            if (rail) {
                b.setTypeface(Theme.condensed); b.setTextSize(15); b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START); b.setPadding(dp(14), 0, dp(8), 0);
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph, null, null, null); b.setCompoundDrawablePadding(dp(12));
                b.setMinHeight(dp(52)); b.setMinimumHeight(dp(52));
                LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(-1, -2); pr.bottomMargin = dp(4); tabs.addView(b, pr); continue;
            }
            // Narrow Plex Condensed labels shrink to fit instead of being cut (large mode, 360dp phones).
            // the label wraps and the bar grows at a large system font (130–200 %), it is never cut or shrunk below 11 sp
            b.setTypeface(Theme.condensed); b.setTextSize(12); b.setPadding(dp(1), dp(8), dp(1), dp(2));
            if (shortWindow()) b.setPadding(dp(1), dp(4), dp(1), dp(2));
            else {
                b.setCompoundDrawablesWithIntrinsicBounds(null, glyph, null, null); b.setCompoundDrawablePadding(dp(2));
                b.setMinHeight(dp(62)); b.setMinimumHeight(dp(62));
            }
            float weight = shortLabels ? (i == 2 ? .6f : 1f) : TAB_WEIGHTS[i];
            tabs.addView(b, new LinearLayout.LayoutParams(0, -2, weight));
        }
        // the indicator rides above the tabs and slides from where it stood on the previous screen
        android.widget.FrameLayout holder = new android.widget.FrameLayout(this);
        holder.addView(tabs, new android.widget.FrameLayout.LayoutParams(-1, -1));
        View marker = new View(this); marker.setBackground(new Livery(Livery.SLANT, SIGNAL, getResources().getDisplayMetrics().density));
        holder.addView(marker, rail ? new android.widget.FrameLayout.LayoutParams(dp(4), dp(28)) : new android.widget.FrameLayout.LayoutParams(dp(36), dp(4)));
        int to = openIndex;
        LinearLayout row = tabs;
        marker.setVisibility(to < 0 ? View.INVISIBLE : View.VISIBLE);
        if (to >= 0) row.post(() -> {
            View target = row.getChildAt(to);
            if (rail) {
                marker.setTranslationX(dp(landscape ? 2 : 10));
                marker.setTranslationY(target.getTop() + (target.getHeight() - dp(28)) / 2f);
            } else {
                marker.setTranslationY(dp(2));
                marker.setTranslationX(target.getLeft() + (target.getWidth() - dp(36)) / 2f);
            }
        });
        if (rail) {
            android.view.View body = root.getChildAt(1);
            root.removeViewAt(1);
            LinearLayout split = row(); split.setGravity(Gravity.TOP);
            View navigationBar = holder;
            if (landscape) {
                ScrollView scroll = new ScrollView(this);
                scroll.setFillViewport(true); scroll.addView(holder);
                navigationBar = scroll;
            }
            split.addView(navigationBar, new LinearLayout.LayoutParams(dp(railWidth()), -1));
            split.addView(body, new LinearLayout.LayoutParams(0, -1, 1));
            root.addView(split, 1, new LinearLayout.LayoutParams(-1, 0, 1));
        } else root.addView(holder);
    }

    /** The cabinet variant is always in sight: the same panel differs between the variants (relays, breakers, wiring). */
    static String variant(ContentValues cabinet) { String v = s(cabinet, "variant_code"); return v.isEmpty() ? "Variant unspecified" : "Variant " + v; }

    /**
     * Another cabinet is opened: everything that names a part, wire, sheet or place of the previous one is cleared in
     * one place (audit 21.10: 3D isolation, map selection or a scheme sheet of cabinet A leaked into cabinet B).
     */
    <T> void background(String title, java.util.concurrent.Callable<T> work, java.util.function.BiConsumer<MainActivity, T> done) {
        background(title, "File error", work, done);
    }

    <T> void background(String title, String failed, java.util.concurrent.Callable<T> work, java.util.function.BiConsumer<MainActivity, T> done) {
        OwnerFileJob.start(this, title, failed, work, done);
    }

    /** A new model package: part ids of the old one mean nothing in it. */
    void resetModelView() { view3d.reset(); }

    void resetForCabinet(long id) {
        PhotoAttachment.clear(this);
        cabinet = id; node = -1; stage = 0; page = "desk"; section = "wires"; device = ""; sectionAuto = true;
        printSearch=""; printPickedOnly=false; printShown=PrintScreen.PAGE; hideCompleted=false;
        pinSearch=null; wireSearch = ""; otherFilter = ""; nodeWireFilter = "all"; partFilter = "all"; wireShow = PAGE; highlightWire = -1; highlightPending = false;
        navigation.clear(); expanded.clear(); scrollMemory.clear(); printSelection.clear(); printJob = -1; undoLabel = null; undoShown = null; popMark = null;
        undoKey=""; undoId = -1; WireByWireScreen.returnTo = -1; WireByWireScreen.advancedAt = -1;
        wireScope = ""; wireCurrent = -1; wireOpen=true; wireQuery=""; wireProblems=false; treeSearch = ""; treeRevealed = -1; picked.clear(); picking = false;
        model3dCode = ""; model3dPos = ""; model3dNode = ""; view3d.reset();
        schemeSheet = -1; schemeFocus = ""; harnessName = "";
        mapSelected = null; mapPanel = ""; mapSearch = ""; mapEdit = false; mapFilter="all"; mapShowAll=false; mapMatrix[8]=0; docScope = ""; docShown = null;
        // the filters of the previous cabinet's remarks, checks and documents do not move into this one (audit 07.11.2026, С2)
        issueFilter = "all"; issueSearch = ""; issuePages = 1; fieldFilter = "attention"; docObject = ""; docPage = 0; verifyWire = -1;
        EquipmentScreen.search = ""; MontageScreen.search = ""; WireByWireScreen.loadSkipped(this, id); WiresScreen.opened.clear(); contactMovedAt=-1;
    }

    void openTab(String tab) { openTab(tab,false); }

    // Only the explicit 3D tab starts the bundled installer. Placement tools can open the map without doing I/O.
    private void openTab(String tab,boolean openBundled) {
        navigation.clear(); node = -1; stage = 0; highlightWire = -1; highlightPending=false; wireShow = PAGE;
        if ("equipment".equals(tab)) wireSearch = "";
        // Open the matching installed or bundled 3D model on first use; other types start on their map.
        if ("map".equals(tab)) CabinetScreen.wholeCabinet(this);
        if (!"map".equals(tab)) mapEdit=false;
        boolean model="map".equals(tab) && !mapEdit && (openBundled
                ? CabinetModelRepository.available(this) : CabinetModelRepository.installed(this));
        page = model ? CabinetScreen.PAGE : tab; render();
    }

    /** Opens a secondary screen so that Back returns to where the operator was. */
    /** Evidence photos of the verification journals; travel inside an exported backup as bytes. */
    java.io.File photoDir() { return new java.io.File(getFilesDir(), Photos.DIR); }

    void push(String next) {
        remember();
        page = next; render();
    }

    /**
     * Theme, gloves and keep-screen in one tap each. Narrow phones get one button that opens the same three
     * actions, so the cabinet name keeps its width.
     */
    void quickModes(LinearLayout bar) {
        String theme = "Theme: " + MoreScreen.themeName(this), gloves = "Glove mode: " + (MoreScreen.gloves(this) ? "on" : "off"),
                awake = "Keep screen on: " + (MoreScreen.keepScreen(this) ? "on" : "off");
        if (!tablet() || narrowText() || windowDp(true) < 680) {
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

    /** A mode in the header band: its icon when off; when on, the icon with the word «вкл» in a green frame (state in words, not only colour). */
    private void modeButton(LinearLayout bar, int glyph, String name, boolean on, View.OnClickListener click) {
        View b;
        boolean label = on && !narrowText() && windowDp(true) >= 400;
        if (label) {
            Button t = button("On", () -> { }, false); t.setOnClickListener(click); t.setTextColor(Theme.HEAD_INK); t.setTextSize(14);
            android.graphics.drawable.Drawable d = getDrawable(glyph).mutate(); d.setTint(Theme.HEAD_INK);
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null); t.setCompoundDrawablePadding(dp(4)); t.setPadding(dp(10), 0, dp(12), 0);
            GradientDrawable frame = outlined(Theme.HEAD_TILE, Theme.HEAD_OK, 12); frame.setStroke(dp(2), Theme.HEAD_OK); t.setBackground(press(frame, 12));
            t.setContentDescription(name); b = t;
        } else {
            android.widget.ImageButton i = icon(glyph, name, click);
            onBand(i);
            if (on) {
                GradientDrawable frame = outlined(Theme.HEAD_TILE, Theme.HEAD_OK, 12);
                frame.setStroke(dp(2), Theme.HEAD_OK); i.setBackground(press(frame, 12));
                i.setSelected(true);
            }
            b = i;
        }
        b.setTooltipText(name);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(label ? -2 : dp(48), dp(48)); p.rightMargin = dp(6); bar.addView(b, p);
    }

    /** Icon tile restyled for the graphite header band. */
    void onBand(android.widget.ImageButton b) { b.setColorFilter(Theme.HEAD_INK); b.setBackground(press(outlined(Theme.HEAD_TILE, Theme.HEAD_TILE, 12), 12)); }

    /** 48dp icon button (prototype .icon-btn: outlined surface tile) with a themed vector glyph and an accessible name. */
    android.widget.ImageButton icon(int drawable, String name, View.OnClickListener click) {
        android.widget.ImageButton b = new android.widget.ImageButton(this);
        b.setImageResource(drawable); b.setColorFilter(INK); b.setContentDescription(name);
        b.setBackground(press(outlined(CARD, Theme.LINE, 12), 12)); b.setOnClickListener(click); tactile(b);
        return b;
    }

    // ================================================================ tree helpers

    /** Snapshot of one cabinet for fast progress calculations during a single render. */
    final class Snapshot {
        final List<ContentValues> nodes = db.allNodes(cabinet), parts = db.allParts(cabinet), wires = db.wires(cabinet);
        final Map<Long, List<ContentValues>> children = new HashMap<>();
        final Map<Long, ContentValues> byId = new HashMap<>();
        Snapshot() {
            for (ContentValues n : nodes) {
                byId.put(Db.id(n), n);
                Long p = n.getAsLong("parent_id");
                long key = p == null ? -1 : p;
                List<ContentValues> l = children.get(key);
                if (l == null) children.put(key, l = new ArrayList<>());
                l.add(n);
            }
        }
        List<ContentValues> kids(long id) { List<ContentValues> l = children.get(id); return l == null ? Collections.emptyList() : l; }
        Set<Long> subtree(long id) {
            Set<Long> out = new HashSet<>(); List<Long> stack = new ArrayList<>(); stack.add(id);
            while (!stack.isEmpty()) { long x = stack.remove(stack.size() - 1); if (out.add(x)) for (ContentValues k : kids(x)) stack.add(Db.id(k)); }
            return out;
        }
        List<String> prefixes(long id) {
            List<ContentValues> l = new ArrayList<>();
            for (long x : subtree(id)) if (byId.containsKey(x)) l.add(byId.get(x));
            return Db.prefixList(l);
        }
        /** {parts, received, mounted, remaining wire operations, total wire operations here} */
        int[] stats(long id) {
            Set<Long> ids = subtree(id);
            int[] r = new int[5];
            for (ContentValues p : parts) if (ids.contains(p.getAsLong("assembly_id"))) {
                r[0]++; if (Db.received(p)) r[1]++; if (Db.mounted(p)) r[2]++;
            }
            Map<Long, Integer> att = Db.attached(wires, prefixes(id));
            for (ContentValues w : wires) {
                Integer ends = att.get(Db.id(w));
                if (ends == null) continue;
                Wiring.State st = Db.state(w);
                r[4] += Db.requiredAt(w, ends); r[3] += Db.remainingAt(w, ends);
            }
            return r;
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        PendingExports.Target target=exports.take(requestCode);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            // a cancelled photo pick: the next photo must not land on the remark or record that waited for this one
            if (requestCode==IMPORT_PHOTO) {
                if (photoFor>=0 || photoForField>=0) toast("Verification saved without a new photo");
                PhotoAttachment.clear(this);
            }
            return;
        }
        Uri uri = data.getData();
        if ((requestCode==EXPORT_FIELD || requestCode==EXPORT_WIRES || requestCode==EXPORT_PRINT) && target==null) {
            toast("Choose the export file again.");return;
        }
        if(target!=null && target.cabinet!=cabinet && requestCode!=EXPORT_FIELD && requestCode!=EXPORT_WIRES
                && requestCode!=EXPORT_PRINT && requestCode!=EXPORT_BACKUP) {
            toast("The active cabinet changed. Restart the export.");return;
        }
        try {
            switch (requestCode) {
                case REQ_PARTS: case REQ_WIRES: case REQ_PASSPORT:
                    MoreScreen.readImport(this, requestCode, uri); break;
                case EXPORT_BACKUP: background("Saving a full backup with photos…", () -> MoreScreen.writeBackup(this, uri), MoreScreen::backupSaved); break;
                case EXPORT_PASSPORT: MoreScreen.write(this, uri, PassportScreen.passportCsv(this)); toast("Equipment passport saved"); break;
                case EXPORT_PARTS: MoreScreen.write(this, uri, PassportScreen.partsCsv(this)); toast("Parts list saved"); break;
                case EXPORT_ERRORS: MoreScreen.write(this, uri,db.errorReportJson(cabinet));toast("Discrepancy report saved");break;
                case EXPORT_REPORT: MoreScreen.write(this, uri, MasterReport.json(this, db, cabinet)); toast("Supervisor report saved"); break;
                case EXPORT_WIRES: background("Saving connections…",()->{
                    MoreScreen.write(this,uri,PassportScreen.wiresCsv(db,target.cabinet));
                    return "Connections saved";
                },MainActivity::toast); break;
                case EXPORT_FIELD: {
                    long id = target.cabinet;
                    background("Saving measurements…", () -> {
                        MoreScreen.write(this, uri, FieldRecords.csv(db, id, java.util.Collections.emptyMap()));
                        return "Measurements and notes saved.";
                    }, MainActivity::toast);
                    break;
                }
                case EXPORT_PROGRESS: MoreScreen.write(this, uri, MoreScreen.progressCsv(this)); toast("Assembly summary saved"); break;
                case EXPORT_JOURNAL_XLSX: {
                    long c = cabinet;
                    background("Saving activity log…", () -> {
                        try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) { // "wt": no tail of a longer old file
                            if (out == null) throw new java.io.IOException("Cannot open the destination file");
                            out.write(Xlsx.write(Docs.journalSheets(db, c)));
                        }
                        return "Activity log saved (Excel)";
                    }, MainActivity::toast);
                    break;
                }
                case EXPORT_PRINT: PrintScreen.exported(this,uri,target); break;
                case EXPORT_DOC_PDF: DocsScreen.saved(this, uri, "pdf"); break;
                case EXPORT_DOC_DOCX: DocsScreen.saved(this, uri, "docx"); break;
                case EXPORT_USB: MoreScreen.write(this, uri, UsbDiagnostics.report(UsbDiagnostics.hostSupported(this), UsbDiagnostics.phone(), UsbDiagnostics.scan(this), usbShowSerial) + (usbProbe.isEmpty() ? "" : "\nT-1000 connection check\n" + usbProbe)); toast("USB report saved"); break;
                case IMPORT_3D:
                    background("Importing connector 3D models…", () -> { try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { return UdxModelRepository.importPackage(this, in); } },
                            (screen, done) -> { UdxScreen.release(screen); screen.alert("Connector 3D models", done); screen.render(); });
                    break;
                case IMPORT_CABINET_3D:
                    background("Importing cabinet 3D model…", () -> { try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { return CabinetModelRepository.importPackage(this, in); } },
                            (screen, done) -> { UdxScreen.release(screen); screen.resetModelView(); screen.alert("Cabinet 3D model", done); screen.render(); });
                    break;
                case EXPORT_INSPECTIONS_CSV: MoreScreen.write(this, uri, VerifyScreen.csv(this)); toast("Verification log saved"); break;
                case EXPORT_INSPECTIONS_JSON: MoreScreen.write(this, uri, VerifyScreen.json(this)); toast("Verification log saved"); break;
                case IMPORT_PHOTO: PhotoAttachment.picked(this,uri); break;
                case IMPORT_TYPE: MoreScreen.previewType(this, MoreScreen.read(this, uri, TypeStore.MAX), MoreScreen.fileName(this, uri)); break;
                case IMPORT_BACKUP: MoreScreen.importBackup(this, uri); break;
                default: break;
            }
        } catch (Exception ex) { alert("File error", ex.getMessage() == null ? ex.toString() : ex.getMessage()); }
    }
}
