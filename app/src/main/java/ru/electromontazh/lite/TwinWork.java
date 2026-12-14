package ru.electromontazh.lite;

import android.content.ContentValues;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.List;
import java.util.Map;

/** An operation belongs to the selected position exactly as in its connection list. Geometry never creates a mark. */
final class TwinWork {
    final int left, total, notes;

    private TwinWork(int left,int total,int notes) {
        this.left=left;
        this.total=total;
        this.notes=notes;
    }

    static TwinWork at(MainActivity a,String code) {
        long node=a.db.findNode(a.cabinet,code);
        List<String> prefixes=node<0 ? Collections.singletonList(code)
                : Db.prefixList(a.db.subtree(a.cabinet,node));
        return count(a.db.wires(a.cabinet),prefixes,a.db.wiresWithOpenRemarks(a.cabinet));
    }

    static final class Target {
        final String code,node;
        final boolean check;
        final TwinWork work;
        Target(String code,String node,boolean check,TwinWork work) {
            this.code=code; this.node=node; this.check=check; this.work=work;
        }
    }

    /** The work filters only navigate one-to-one mappings. Name matches stay in the ordinary search. */
    static List<Target> targets(CabinetSceneManifest scene,List<String[]> mappings,
            List<ContentValues> assemblies,List<ContentValues> wires) {
        return targets(scene,mappings,assemblies,wires,Collections.emptySet());
    }

    static List<Target> targets(CabinetSceneManifest scene,List<String[]> mappings,
                                List<ContentValues> assemblies,List<ContentValues> wires,Set<Long> reports) {
        Map<String,String> byCode=new LinkedHashMap<>(), byPart=new HashMap<>();
        Set<String> repeated=new HashSet<>(), shared=new HashSet<>(), check=new HashSet<>();
        for (String[] mapping:mappings) {
            if (mapping.length<2 || mapping[0].isEmpty()) continue;
            CabinetSceneManifest.Node part=scene.selectOf(mapping[1]);
            if (part==null || !part.inScene) continue;
            String code=mapping[0],node=part.node;
            String first=byCode.putIfAbsent(code,node), other=byPart.putIfAbsent(node,code);
            if (first!=null && !first.equals(node)) repeated.add(code);
            if (other!=null && !other.equals(code)) shared.add(node);
            if (!part.poseRisk.isEmpty() || mapping.length>11 && "CHECK".equals(mapping[11])
                    || mapping.length>13 && !mapping[13].isEmpty()) check.add(code);
        }
        Map<String,Long> ids=new HashMap<>();
        for (ContentValues assembly:assemblies) {
            String name=ImportModel.normKey(Db.s(assembly,"name"));
            if (ids.put(name,Db.id(assembly))!=null) ids.put(name,-1L);
        }
        List<Target> result=new ArrayList<>();
        for (Map.Entry<String,String> link:byCode.entrySet()) {
            if (Thread.currentThread().isInterrupted()) return Collections.emptyList();
            String code=link.getKey();
            if (shared.contains(link.getValue()) || repeated.contains(code)) continue;
            Long id=ids.get(ImportModel.normKey(code));
            if (id!=null && id<0) continue;
            List<String> prefixes=id==null ? Collections.singletonList(code)
                    : Db.prefixList(Db.subtree(assemblies,id));
            TwinWork work=count(wires,prefixes,reports);
            if (work.total>0) result.add(new Target(code,link.getValue(),check.contains(code),work));
        }
        result.sort((x,y)->Wiring.natCompare(x.code,y.code));
        return result;
    }

    static TwinWork count(List<ContentValues> all,List<String> prefixes) {
        return count(all,prefixes,Collections.emptySet());
    }

    private static TwinWork count(List<ContentValues> all,List<String> prefixes,Set<Long> reports) {
        Map<Long,Integer> attached=Db.attached(all,prefixes);
        int left=0, total=0, notes=0;
        for (ContentValues wire:all) {
            Integer ends=attached.get(Db.id(wire));
            if (ends==null) continue;
            total+=Db.requiredAt(wire,ends);
            left+=Db.remainingAt(wire,ends);
            if (reports.contains(Db.id(wire)) || !Db.s(wire,"field_note").trim().isEmpty()) notes++;
        }
        return new TwinWork(left,total,notes);
    }
}
