package ru.electromontazh.lite;

import android.os.Bundle;

/**
 * What the cabinet 3D shows: the selected part, hidden parts and groups, isolation, explode, full screen and the card's
 * 3D tab. One object instead of eleven activity fields (audit 21.10, stage 5): it is saved, restored and reset as a
 * whole, so a new cabinet or a new model package never inherits part ids that mean nothing in it.
 */
final class CabinetViewState {
    /** Selected scene unit ("" = none). */
    String selected = "";
    String treeChoice="",wholeTreeChoice="";
    private String sceneKey="";

    void bind(String key) {
        if (!sceneKey.isEmpty() && !sceneKey.equals(key)) reset();
        sceneKey=key;
    }
    android.os.Bundle groupSearch;
    /** Hidden groups: null = the package defaults until the first change, "" = none (migrated to parts once). */
    String hiddenGroups;
    String view = "iso";
    boolean full;
    boolean reframe;
    /** 0 = assembled … 1 = fully exploded. */
    float explode;
    /** Object the full screen opened on. */
    String focus = "";
    String hiddenParts = "", isolated = "";
    /** Card 3D tab: the whole cabinet around the object / the connector in detail; cardFor = object the tab was set for. */
    boolean cardWhole, cardDetail;
    /** The isolated object is an assembly unit shown alone: no neighbours around it (owner 25.10.2026). */
    boolean alone;
    /**
     * The model shows one object of a card: assembled, isolation of its own; what the fitter hid in the whole cabinet,
     * the stage view and the explode stay as they were for the «3D-модель» tab (audit 25.10.2026).
     */
    boolean card;
    /** Full screen: the bottom panel folded down to one row, so the model is not covered (Codex audit, tablet). */
    boolean barFolded;
    String cardFor = "";
    String cardHidden,cardView="iso",wholeSelected="";
    /** The caller stays the same when a full-screen search exits isolation. */
    boolean fullFromCard;
    String connectorFace="iso";
    boolean cardManual,freshView,newViewer;
    float cardExplode;

    float spread() { return card?cardExplode:explode; }
    void spread(float value) { if (card) cardExplode=value; else explode=value; }
    String direction() { return card?cardView:view; }
    void direction(String value) { if (card) cardView=value; else view=value; }
    int visibleStage() { return card?0:stage; }
    void manualVisibility() {
        if (card) cardManual=true;
        else stage=0;
        focus="";
    }
    void setHidden(String ids) {
        if (card) cardHidden=ids;
        else { hiddenParts=ids; hiddenGroups=""; }
    }
    void beginCard() {
        if (!card) { wholeSelected=selected; wholeTreeChoice=treeChoice; }
        treeChoice="";
        cardHidden=null; cardView="iso"; cardManual=false; cardExplode=0;
        card=true; freshView=true; cardWhole=false;
    }

    /** «Вид по этапу сборки»: 0 = whole cabinet, 1…10 = what stands by the end of that stage. */
    int stage;

    void reset() {
        sceneKey="";
        treeChoice=wholeTreeChoice="";
        reframe=false;
        groupSearch=null;
        cardManual=freshView=newViewer=fullFromCard=false;
        connectorFace="iso";
        cardHidden=null; cardView="iso"; wholeSelected=""; cardExplode=0;
        selected = ""; hiddenGroups = null; view = "iso"; full = false; explode = 0; focus = ""; hiddenParts = ""; isolated = "";
        cardWhole = false; cardDetail = false; cardFor = ""; barFolded = false; stage = 0; alone = false; card = false;
    }

    void save(Bundle b) {
        b.putString("savedScene",sceneKey);
        b.putString("treeChoice",treeChoice); b.putString("wholeTreeChoice",wholeTreeChoice);
        b.putBoolean("fullFromCard",fullFromCard);
        b.putString("connectorFace",connectorFace);
        b.putString("cardHidden",cardHidden); b.putString("cardView",cardView);
        b.putString("wholeSelected",wholeSelected);
        b.putBoolean("cardManual",cardManual); b.putFloat("cardExplode",cardExplode);
        if (groupSearch!=null) b.putBundle("cabinetGroupSearch",groupSearch);
        b.putString("cabinetNode", selected); b.putString("cabinetHidden", hiddenGroups); b.putString("cabinetView", view); b.putBoolean("cabinetFull", full);
        b.putString("cabinetHiddenParts", hiddenParts); b.putString("cabinetIsolated", isolated); b.putString("cabinetFocus", focus); b.putString("cardFor", cardFor);
        b.putBoolean("cardWhole", cardWhole); b.putBoolean("cardDetail", cardDetail); b.putFloat("cabinetExplode", explode); b.putBoolean("barFolded", barFolded); b.putInt("cabinetStage", stage); b.putBoolean("cabinetAlone", alone); b.putBoolean("cabinetCard", card);
    }

    /** The whole-cabinet view between launches (fitter-hmi §4): hidden parts and groups, camera side, explode, stage. */
    void store(android.content.SharedPreferences p) {
        if (sceneKey.isEmpty()) return;
        android.content.SharedPreferences.Editor e = p.edit().putString("v3d.key",sceneKey).putString("v3d.hiddenParts", hiddenParts).putString("v3d.view", view)
                .putFloat("v3d.explode", explode).putInt("v3d.stage", stage);
        if (hiddenGroups == null) e.remove("v3d.hiddenGroups"); else e.putString("v3d.hiddenGroups", hiddenGroups);
        e.apply();
    }

    void load(android.content.SharedPreferences p) {
        sceneKey=p.getString("v3d.key","");
        if (sceneKey.isEmpty()) { reset(); return; }
        hiddenParts = p.getString("v3d.hiddenParts", ""); view = p.getString("v3d.view", "iso");
        explode = Math.max(0f, Math.min(1f, p.getFloat("v3d.explode", 0f))); stage = p.getInt("v3d.stage", 0);
        hiddenGroups = p.contains("v3d.hiddenGroups") ? p.getString("v3d.hiddenGroups", "") : null;
    }

    void restore(Bundle b) {
        sceneKey=b.getString("savedScene","");
        treeChoice=b.getString("treeChoice",""); wholeTreeChoice=b.getString("wholeTreeChoice","");
        fullFromCard=b.getBoolean("fullFromCard",b.getBoolean("cabinetCard") && b.getBoolean("cabinetFull"));
        connectorFace=b.getString("connectorFace","iso");
        cardHidden=b.getString("cardHidden"); cardView=b.getString("cardView","iso");
        wholeSelected=b.getString("wholeSelected","");
        cardManual=b.getBoolean("cardManual");
        cardExplode=Math.max(0f,Math.min(1f,b.getFloat("cardExplode",0f)));
        groupSearch=b.getBundle("cabinetGroupSearch");
        selected = b.getString("cabinetNode", ""); hiddenGroups = b.getString("cabinetHidden"); view = b.getString("cabinetView", "iso"); full = b.getBoolean("cabinetFull", false);
        hiddenParts = b.getString("cabinetHiddenParts", ""); isolated = b.getString("cabinetIsolated", ""); focus = b.getString("cabinetFocus", ""); cardFor = b.getString("cardFor", "");
        cardWhole = b.getBoolean("cardWhole", false); cardDetail = b.getBoolean("cardDetail", false); explode = Math.max(0f, Math.min(1f, b.getFloat("cabinetExplode", 0f))); barFolded = b.getBoolean("barFolded", false); stage = b.getInt("cabinetStage", 0); alone = b.getBoolean("cabinetAlone", false); card = b.getBoolean("cabinetCard", false);
    }
}
