package ru.electromontazh.lite;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure wiring rules (no Android dependencies, covered by unit tests).
 *
 * One row of the connection table = one physical conductor or one special operation.
 * Each end is tracked independently: the UD.X side may be finished long before LA.A01.
 */
final class Wiring {
    private Wiring() {}

    static final String NORMAL = "normal", SCREEN = "screen", RESERVE = "reserve", OPEN = "open", PE = "pe";
    static final String[] KINDS = {NORMAL, SCREEN, RESERVE, OPEN, PE};
    static final String[] KIND_LABELS = {"Standard connection", "Shield", "Spare (sleeve)", "Open end", "Protective earth (PE)"};

    /** Zones of the cabinet used for filters and route hints. */
    static final String Z_LA = "LA", Z_TOP = "TOP", Z_BOTTOM = "BOTTOM", Z_GROUND = "GROUND", Z_INTERNAL = "INTERNAL", Z_NONE = "";

    private static final Pattern NUMBERED_CORE = Pattern.compile("^\\d{1,3}\\s*-\\s*([A-Za-zА-Яа-яЁё].*)$");
    private static final Pattern BRACKET_CABLE = Pattern.compile("\\(([^()]+)\\)\\s*$");
    private static final Pattern TOP = Pattern.compile("^UD\\.X07[1-9]([.:\\s].*)?$");
    private static final Pattern BOTTOM = Pattern.compile("^UD\\.X08[0-2]([.:\\s].*)?$");
    private static final Pattern GROUND = Pattern.compile("^(UD\\.XT062([.:\\s].*)?|КОРПУС.*|ШПИЛЬКА.*|ЗАЗЕМЛЕНИЕ НА ПАНЕЛЬ|.*\\.PE(\\..*)?)$");
    /** Latin "PE" and the Cyrillic look-alike "РЕ" often typed in Russian documents. */
    private static final Pattern PE_TOKEN = Pattern.compile("(^|[^A-ZА-Я0-9])(PE|РЕ)([^A-ZА-Я]|$)");
    private static final Pattern MARK_PAIRS = Pattern.compile("(\\d{1,3})\\s*[xхХ×X*]\\s*(\\d{1,3})\\s*[xхХ×X*]\\s*(\\d+(?:[.,]\\d+)?)");
    private static final Pattern MARK_CORES = Pattern.compile("(\\d{1,3})\\s*[xхХ×X*]\\s*(\\d+(?:[.,]\\d+)?)");

    static String upper(String s) { return s == null ? "" : s.trim().toUpperCase(Locale.ROOT).replace('Ё', 'Е'); }

    /** A cabinet has a limited set of distinct positions; caching keeps progress screens fast on phones. */
    private static final Map<String, String> NORM_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String[]> PREFIX_CACHE = new ConcurrentHashMap<>();

    /** "-LA.A01.X2" -> "LA.A01.X2"; "+249.20" -> "249.20"; collapses inner whitespace. */
    static String normPos(String s) {
        if (s == null) return "";
        String cached = NORM_CACHE.get(s);
        if (cached != null) return cached;
        String p = upper(s).replaceAll("\\s+", " ");
        while (!p.isEmpty() && (p.charAt(0) == '-' || p.charAt(0) == '+' || p.charAt(0) == '=' || p.charAt(0) == ' ')) p = p.substring(1);
        p = p.trim();
        if (NORM_CACHE.size() > 50000) NORM_CACHE.clear();
        NORM_CACHE.put(s, p);
        return p;
    }

    /**
     * Equipment positions of a passport item: "JH.K01, JH.K02; HD.K04" -> [JH.K01, JH.K02, HD.K04].
     * Positions never contain spaces, so "JH. A02" is read as "JH.A02".
     */
    static java.util.List<String> splitPositions(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        for (String part : raw.split("[,;\\n]")) {
            String p = normPos(part).replace(" ", "");
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    /** Marker texts used in the table instead of a real contact. */
    static boolean isMarker(String pos) {
        String p = normPos(pos);
        return reserveMarker(p) || openMarker(p) || p.equals("—") || p.equals("-") || p.equals("–");
    }

    // Only whole English marker names: OPEN1 or SPARE.RELAY may be real equipment tags.
    private static boolean openMarker(String p) {
        return p.startsWith("ОТКР") || p.equals("OPEN") || p.equals("OPEN END") || p.equals("UNTERMINATED END");
    }

    private static boolean reserveMarker(String p) {
        return p.startsWith("РЕЗЕРВ") || p.equals("RESERVE") || p.equals("SPARE")
                || p.equals("SPARE CONDUCTOR") || p.equals("SPARE (SLEEVE)");
    }

    private static boolean isShieldCore(String c) {
        return c.startsWith("ЭКРАН") || c.startsWith("ЭКР.") || c.equals("SHIELD") || c.equals("SCREEN")
                || c.startsWith("SHIELD (") || c.startsWith("SCREEN (");
    }

    /** A real equipment position that must be physically wired. */
    static boolean isRealPoint(String pos) { return !normPos(pos).isEmpty() && !isMarker(pos); }

    /**
     * Cable that a core belongs to. Explicit cable always wins.
     * "1-W.JH012" -> "W.JH012", "Бел. (W.JH001)" -> "W.JH001".
     * A standalone wire such as "LA1305.001" or "JH0102.006" has no cable.
     */
    static String cableOf(String cable, String core) {
        String c = cable == null ? "" : cable.trim();
        if (!c.isEmpty()) return c;
        String k = core == null ? "" : core.trim();
        Matcher m = BRACKET_CABLE.matcher(k);
        if (m.find()) return m.group(1).trim();
        m = NUMBERED_CORE.matcher(k);
        if (m.matches()) return m.group(1).trim();
        return "";
    }

    /** Short core label inside a cable: "1", "Бел.", "Экран". */
    static String coreLabel(String cable, String core) {
        String k = core == null ? "" : core.trim();
        String cab = cableOf(cable, core);
        if (k.isEmpty()) return "";
        if (cab.isEmpty()) return k;
        Matcher m = BRACKET_CABLE.matcher(k);
        if (m.find() && m.group(1).trim().equalsIgnoreCase(cab)) return k.substring(0, m.start()).trim();
        m = NUMBERED_CORE.matcher(k);
        if (m.matches() && m.group(1).trim().equalsIgnoreCase(cab)) return k.substring(0, k.indexOf('-')).trim();
        return k;
    }

    /** Parses explicit kind (English or Russian); returns null for an unknown value, "" for blank. */
    static String parseKind(String raw) {
        String k = upper(raw);
        if (k.isEmpty()) return "";
        if (k.equals("NORMAL") || k.equals("STANDARD CONNECTION") || k.startsWith("ОБЫЧ") || k.equals("ПРОВОД") || k.equals("ЖИЛА")) return NORMAL;
        if (k.equals("SCREEN") || k.equals("SHIELD") || k.startsWith("ЭКРАН")) return SCREEN;
        if (reserveMarker(k)) return RESERVE;
        if (openMarker(k)) return OPEN;
        if (k.equals("PE") || k.equals("PROTECTIVE EARTH") || k.equals("PROTECTIVE EARTH (PE)") || k.startsWith("ЗАЗЕМЛ") || k.equals("ЗЕМЛЯ")) return PE;
        return null;
    }

    /** Kind from explicit value, otherwise from the core text and endpoint markers. */
    static String detectKind(String explicit, String core, String from, String to) {
        String k = parseKind(explicit);
        if (k != null && !k.isEmpty()) return k;
        String c = upper(core);
        if (isShieldCore(c)) return SCREEN;
        if (reserveMarker(c)) return RESERVE;
        if (openMarker(c)) return OPEN;
        String f = normPos(from), t = normPos(to);
        if (reserveMarker(f) || reserveMarker(t)) return RESERVE;
        if (openMarker(f) || openMarker(t)) return OPEN;
        if (PE_TOKEN.matcher(c).find()) return PE;
        return NORMAL;
    }

    static String kindLabel(String kind) {
        for (int i = 0; i < KINDS.length; i++) if (KINDS[i].equals(kind)) return KIND_LABELS[i];
        return KIND_LABELS[0];
    }

    /** Separate finishing operation (cambric / open-end dressing) is required. */
    static boolean needsSleeve(String kind) { return RESERVE.equals(kind) || OPEN.equals(kind); }

    static String sleeveLabel(String kind) { return OPEN.equals(kind) ? "Open end finished" : SCREEN.equals(kind) ? "Free shield end finished" : "Sleeve fitted"; }

    /** A reserve with both ends free has a cambric on each end (owner 26.10.2026, Q7): «… · откуда» / «… · куда». */
    static String sleeveLabel(String kind, boolean second, boolean two) { return sleeveLabel(kind) + (two ? second ? " · destination" : " · origin" : ""); }

    /** The start of a screen grounded to the panel body (owner 26.10.2026, Q3); the pin says where, if the data tell it. */
    static final String PANEL_GROUND = "Panel Ground";
    static boolean isPanelGround(String point) { return normPos(point).equals(upper(PANEL_GROUND)); }

    /**
     * Both ends on one terminal block or connector (7 between UD.XT036 points, 2 inside JH.A02.X3.2): a jumper, said
     * the same in every list whatever node is open (owner 26.10.2026, Q6).
     */
    static boolean isJumper(String from, String to) { return isRealPoint(from) && isRealPoint(to) && normPos(from).equals(normPos(to)); }

    static String zone(String pos) {
        String p = normPos(pos);
        if (p.isEmpty() || isMarker(pos)) return Z_NONE;
        if (p.startsWith("LA.A01")) return Z_LA;
        if (TOP.matcher(p).matches()) return Z_TOP;
        if (BOTTOM.matcher(p).matches()) return Z_BOTTOM;
        if (isPanelGround(p) || GROUND.matcher(p).matches()) return Z_GROUND;
        return Z_INTERNAL;
    }

    static String zoneLabel(String zone) {
        switch (zone) {
            case Z_LA: return "Equipment block";
            case Z_TOP: return "Top of panel";
            case Z_BOTTOM: return "Bottom of panel";
            case Z_GROUND: return "Protective earth";
            case Z_INTERNAL: return "Inside the panel";
            default: return "";
        }
    }

    /**
     * Equipment prefix matching. "LA.A01" matches "-LA.A01.X10"; "JH" matches "JH.A03.X1";
     * "UD.X077" does NOT match "UD.X0771". A trailing '*' means raw prefix ("UD.X07*").
     */
    static boolean matchesPrefix(String pos, String prefix) { return matchesNorm(normPos(pos), normPos(prefix)); }

    private static boolean matchesNorm(String p, String x) {
        if (x.isEmpty() || p.isEmpty()) return false;
        if (x.endsWith("*")) return p.startsWith(x.substring(0, x.length() - 1));
        if (!p.startsWith(x)) return false;
        if (p.length() == x.length()) return true;
        char next = p.charAt(x.length());
        return next == '.' || next == ':' || next == ' ';
    }

    static boolean matchesAny(String pos, String prefixes) {
        if (prefixes == null) return false;
        String[] list = PREFIX_CACHE.get(prefixes);
        if (list == null) {
            String[] raw = prefixes.split("[,;\\n]");
            list = new String[raw.length];
            for (int i = 0; i < raw.length; i++) list[i] = normPos(raw[i]);
            if (PREFIX_CACHE.size() > 1000) PREFIX_CACHE.clear();
            PREFIX_CACHE.put(prefixes, list);
        }
        String p = normPos(pos);
        for (String x : list) if (matchesNorm(p, x)) return true;
        return false;
    }

    /** Cores in a cable from its mark: "2х2х0,75" -> 4, "4x1.5" -> 4, otherwise -1 (verify by documentation). */
    static int coresFromMark(String mark) {
        String m = mark == null ? "" : mark;
        int total = 0;
        for (String part : m.split("\\+")) {
            Matcher a = MARK_PAIRS.matcher(part);
            if (a.find()) { total += Integer.parseInt(a.group(1)) * Integer.parseInt(a.group(2)); continue; }
            Matcher b = MARK_CORES.matcher(part);
            if (b.find()) total += Integer.parseInt(b.group(1));
        }
        return total > 0 ? total : -1;
    }

    static boolean isPe(String kind, String core, String cable) {
        return PE.equals(kind) || PE_TOKEN.matcher(upper(core)).find() || PE_TOKEN.matcher(upper(cable)).find();
    }

    /** Status of one conductor. */
    static final class State {
        final boolean needA, needB, needSleeve, needSleeve2, doneA, doneB, sleeve, sleeve2;
        State(String kind, String from, String to, boolean doneA, boolean doneB, boolean sleeve) { this(kind, from, to, doneA, doneB, sleeve, false); }
        State(String kind, String from, String to, boolean doneA, boolean doneB, boolean sleeve, boolean sleeve2) { this(kind, from, to, "", "", doneA, doneB, sleeve, sleeve2); }
        State(String kind, String from, String to, String fromPin, String toPin, boolean doneA, boolean doneB, boolean sleeve, boolean sleeve2) {
            this.needA = isRealPoint(from); this.needB = isRealPoint(to);
            // a screen with one end free («Откр.» in the table) has that end dressed like any free end (owner 27.10.2026, Q9)
            boolean freeScreenEnd = SCREEN.equals(kind) && needA != needB
                    && (openMarker(normPos(needA ? toPin : fromPin)) || openMarker(normPos(needA ? to : from)));
            this.needSleeve = needsSleeve(kind) || freeScreenEnd;
            // a reserve with both ends free: a cambric on each end, two marks (owner 26.10.2026, Q7)
            this.needSleeve2 = needSleeve && !needA && !needB;
            this.doneA = doneA; this.doneB = doneB; this.sleeve = sleeve; this.sleeve2 = sleeve2;
        }
        int sleeves() { return (needSleeve ? 1 : 0) + (needSleeve2 ? 1 : 0); }
        int sleevesDone() { return (needSleeve && sleeve ? 1 : 0) + (needSleeve2 && sleeve2 ? 1 : 0); }
        boolean sleevesComplete() { return sleevesDone() == sleeves(); }
        int required() { return (needA ? 1 : 0) + (needB ? 1 : 0) + sleeves(); }
        int done() { return (needA && doneA ? 1 : 0) + (needB && doneB ? 1 : 0) + sleevesDone(); }
        boolean complete() { return required() > 0 && done() == required(); }
        /**
         * A conductor (not a reserve / open core) with a device on one end only: the other end is not in the table
         * (R1-0271, R1-0321, GND.001 — ENGINEERING_GAPS G8). Its one mark is not «Подключено» without saying so.
         */
        boolean otherEndUnknown() { return !needSleeve && needA != needB; }
    }

    /** Natural order: a2 &lt; a10, 6:B &lt; 12:A. */
    static int natCompare(String a, String b) {
        String x = upper(a), y = upper(b);
        int i = 0, j = 0;
        while (i < x.length() && j < y.length()) {
            char c = x.charAt(i), d = y.charAt(j);
            if (Character.isDigit(c) && Character.isDigit(d)) {
                int si = i, sj = j;
                while (i < x.length() && Character.isDigit(x.charAt(i))) i++;
                while (j < y.length() && Character.isDigit(y.charAt(j))) j++;
                String nx = x.substring(si, i).replaceFirst("^0+(?=.)", ""), ny = y.substring(sj, j).replaceFirst("^0+(?=.)", "");
                if (nx.length() != ny.length()) return nx.length() - ny.length();
                int cmp = nx.compareTo(ny);
                if (cmp != 0) return cmp;
            } else {
                if (c != d) return c - d;
                i++; j++;
            }
        }
        return (x.length() - i) - (y.length() - j);
    }
}
