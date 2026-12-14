package ru.electromontazh.lite;

import java.util.Map;
import java.util.function.Function;

/**
 * The one free end is stored in sleeve_done even when it is the "to" end.
 * With two free ends the same column is A, and sleeve_b_done is B. Match by
 * physical side first so that changing an address cannot manufacture work.
 */
final class SleeveTransfer {
    private static final int NONE=0, A=1, B=2, SINGLE=4;
    final boolean first, second, moved;
    final int removed;

    SleeveTransfer(Map<String,String> before,Function<String,String> after) {
        Wiring.State old=state(before::get), next=state(after);
        boolean same=java.util.Objects.equals(before.get("kind"),after.apply("kind"));
        // Unrelated changes (notably a source reference) must leave even legacy bits untouched.
        if (same && firstSide(old)==firstSide(next) && old.needSleeve2==next.needSleeve2) {
            first=old.sleeve;
            second=old.sleeve2;
            removed=0;
            moved=false;
            return;
        }
        int was=marked(old);
        int keep=same?was:NONE;
        int target=firstSide(next);
        first=(keep & target)!=0;
        second=next.needSleeve2 && (keep & B)!=0;
        removed=Integer.bitCount(was)-(first?1:0)-(second?1:0);
        moved=(was & B)!=0 && (first && target==B && old.needSleeve2
                || second && firstSide(old)==B);
    }

    private static Wiring.State state(Function<String,String> row) {
        return new Wiring.State(row.apply("kind"),row.apply("from_point"),row.apply("to_point"),
                row.apply("from_pin"),row.apply("to_pin"),false,false,
                "1".equals(row.apply("sleeve_done")),"1".equals(row.apply("sleeve_b_done")));
    }

    private static int firstSide(Wiring.State s) {
        if (!s.needSleeve) return NONE;
        if (!s.needA) return A;
        return s.needB?SINGLE:B;
    }

    private static int marked(Wiring.State s) {
        return (s.sleeve?firstSide(s):NONE) | (s.needSleeve2 && s.sleeve2?B:NONE);
    }

    static SleeveTransfer preview(Map<String,String> old,Map<String,String> update) {
        return new SleeveTransfer(old,key->update.getOrDefault(key,old.get(key)));
    }

    String notice() {
        String loss=removed==0?"":removed==1?" · marker tube/outline mark removed"
                :" · both marks of the tubes shall be removed";
        return loss+(moved?" · \"Where\" end mark retained":"");
    }
}
