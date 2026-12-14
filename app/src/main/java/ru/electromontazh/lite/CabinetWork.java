package ru.electromontazh.lite;

import android.content.ContentValues;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The fitter's work by the cabinet's route: its package names the stages, marks and wire ends (docs/CABINET_PACKAGE_RU.md);
 * here are the counts and the few rules of the KD that still read the tree. Navigation metadata never creates source rows.
 */
final class CabinetWork {
    /** Places of the connectors in the tree of the first type (its СБ, лист 2); old names kept for its cabinets. */
    static final String UPPER = "Upper connectors", LOWER = "Lower connectors";

    /**
     * Unique physical montage operations, each counted once: assembly milestones and equipment
     * installation (installations, milestones are their subset), wire ends A/B, and separately
     * tracked reserve cambric / open-end dressing. Printing, consumables and QC are never counted.
     */
    static final class Progress {
        int installations, installed, milestones, milestonesDone, ends, endsDone, special, specialDone;
        int total() { return installations + ends + special; }
        int done() { return installed + endsDone + specialDone; }
        int remaining() { return total() - done(); }
        /** Floor, so 100 means every counted operation is marked; -1 = nothing defined (never 100%). */
        int percent() { return total() == 0 ? -1 : (int) (100L * done() / total()); }
        boolean complete() { return total() > 0 && done() == total(); }
        String percentText() { return percent() < 0 ? "—" : percent() + "%"; }
        String label() {
            if (complete()) return "All listed operations complete";
            List<String> text = new ArrayList<>();
            if (installations > installed) text.add("Installation tasks left: " + (installations - installed));
            if (ends > endsDone) text.add("Wire ends left: " + (ends - endsDone));
            if (special > 0 && specialDone < special) text.add("Sleeves and end finishing left: " + (special - specialDone));
            return text.isEmpty() ? "No operations listed" : String.join(" · ", text);
        }
    }
    static String panelLabel(String name) {
        if (name.matches("Панель в сборе №[234]") || name.matches("(?i)Panel assembly (?:no\\. |#)?[234]")) return name.substring(name.length()-1) + "0";
        return name;
    }
    static String panelFullTitle(Db db,long cabinet,String name) {
        if(panelLabel(name).equals(name))return name;
        String suffix=".0"+panelLabel(name)+"SB";
        for(ContentValues part:db.allParts(cabinet))if(Db.s(part,"designation").endsWith(suffix) || Db.s(part,"designation").endsWith(".0"+panelLabel(name)+"СБ"))return Db.s(part,"designation")+" · "+Db.s(part,"name");
        return name;
    }
    static boolean functional(String code) {
        return code.equals("LA.A01") || code.matches("(?:JH|JB|DC|HD)\\.[A-Z]+[0-9]+") || code.matches("UD\\.XT[0-9]+") ;
    }
    static String partCode(Db db,long cabinet,ContentValues part) {
        String cached=db.cachedPartCode(cabinet,part);if(cached!=null)return cached;
        return partCode(route(db,cabinet),part);
    }
    /** The mark code of a composition row by the cabinet's route: a device's own row is the device's mark (objects.csv part). */
    static String partCode(CabinetProfile route,ContentValues part) {
        String key=Db.s(part,"source_key"),device=route==null?null:route.synonym(part);
        return device!=null?device:"BOM|"+(key.isEmpty()?"id:"+Db.id(part):key);
    }
    static List<String> functionalObjects(Db db,long cabinet) {
        List<String> result=new ArrayList<>();
        for(ContentValues n:db.allNodes(cabinet)) {String code=Db.s(n,"name"); if(functional(code)&&!result.contains(code))result.add(code);}
        Collections.sort(result,Wiring::natCompare); return result;
    }
    /**
     * The route the cabinet is counted by: the package of its type, found by its revision or rows
     * ({@link TypeStore#packageOf}) — or a type's route file; null for a type without a route.
     */
    static CabinetProfile route(Db db,long cabinet) { return db.hasWorkSnapshot(cabinet)?db.snapshotProfile():CabinetProfile.of(db.app,db,cabinet); }
    /** Name of stage {@code n} (1-based) of the cabinet's route, «этап n» when it has none. */
    static String stageTitle(Db db,long cabinet,int n) {
        CabinetProfile r=route(db,cabinet);
        return r!=null&&n>=1&&n<=r.stages.size()?r.stages.get(n-1).title:"Stage "+n;
    }
    /** Progress of stage {@code stage} (1-based) by the cabinet's package; empty when it has none. */
    static Progress progress(Db db,long cabinet,int stage) {
        boolean ownSnapshot=!db.hasWorkSnapshot(cabinet);if(ownSnapshot)db.beginWorkSnapshot(cabinet);
        try{CabinetProfile r=route(db,cabinet);return r==null||stage<1||stage>r.stages.size()?new Progress():r.progress(db,cabinet,stage-1);}
        finally{if(ownSnapshot)db.endWorkSnapshot();}
    }
    static Progress cabinetProgress(Db db,long cabinet) {
        boolean ownSnapshot=!db.hasWorkSnapshot(cabinet);if(ownSnapshot)db.beginWorkSnapshot(cabinet);
        try{return cabinetProgressSnapshot(db,cabinet);}finally{if(ownSnapshot)db.endWorkSnapshot();}
    }
    private static Progress cabinetProgressSnapshot(Db db,long cabinet) {
        CabinetProfile r=route(db,cabinet);
        if(r!=null)return r.cabinetProgress(db,cabinet);
        // a type without a route: one root assembly — one mark, and every wire end
        Progress p=new Progress();
        for(ContentValues n:db.nodes(cabinet,-1))addInstallation(p,db,cabinet,Db.s(n,"name"));
        for(ContentValues w:db.wires(cabinet))addEnds(p,w,3,true);return p;
    }
    /** Generic model: one root assembly = one "Сборка выполнена" mark plus the wire ends located in it. */
    static Progress nodeProgress(Db db,long cabinet,ContentValues root) {
        boolean ownSnapshot=!db.hasWorkSnapshot(cabinet);if(ownSnapshot)db.beginWorkSnapshot(cabinet);
        try {
            Progress p=new Progress();addInstallation(p,db,cabinet,Db.s(root,"name"));
            Map<Long,Integer> attached=Db.attached(db.wires(cabinet),Db.prefixList(db.subtree(cabinet,Db.id(root))));
            for(ContentValues w:db.wires(cabinet)){Integer mask=attached.get(Db.id(w));if(mask!=null)addEnds(p,w,mask,true);}
            return p;
        } finally {if(ownSnapshot)db.endWorkSnapshot();}
    }
    private static void addInstallation(Progress p,Db db,long cabinet,String code) {
        boolean done=db.objectInstalled(cabinet,code); // a root assembly of a type without a route: «Сборка выполнена»
        p.installations++;if(done)p.installed++;
        p.milestones++;if(done)p.milestonesDone++;
    }
    private static void addEnds(Progress p,ContentValues w,int mask,boolean sleeves) {
        if(mask==0)return;Wiring.State state=Db.state(w);
        if((mask&1)!=0&&state.needA){p.ends++;if(state.doneA)p.endsDone++;}
        if((mask&2)!=0&&state.needB){p.ends++;if(state.doneB)p.endsDone++;}
        if(sleeves&&state.needSleeve){p.special+=state.sleeves();p.specialDone+=state.sleevesDone();}
    }
}
