package ru.electromontazh.lite;

import static ru.electromontazh.lite.Db.s;

import android.content.ContentValues;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class InternalConnections {
    enum Group {
        ALL("All"),
        CONNECTORS("Connections from connectors"),
        DEVICES("Device to device"),
        TERMINALS_TO_DEVICES("Terminal to device"),
        TERMINALS("Terminal to terminal"),
        REVIEW("Clarify location or contact");

        final String label;
        Group(String label) { this.label = label; }
    }

    enum Order {
        TABLE("Table order"),
        SHORTEST("Shortest first"),
        LONGEST("Longest first");

        final String label;
        Order(String label) { this.label = label; }
    }

    static final class Row {
        final ContentValues wire;
        final Group group;
        final Long mm;
        final String length;

        Row(ContentValues wire, Group group, Long mm, String length) {
            this.wire = wire;
            this.group = group;
            this.mm = mm;
            this.length = length;
        }
    }

    private static final Pattern LENGTH = Pattern.compile("([0-9]+(?:[.,][0-9]+)?)[\\s\\u00a0]*(мм|см|м)?");
    private static final Pattern ZERO = Pattern.compile("0+(?:[.,]0+)?(?:[\\s\\u00a0]*(?:мм|см|м))?");
    private static final Pattern PLACE = Pattern.compile("[0-9]+(?:[.][0-9]+)+");

    private InternalConnections() {}

    static Set<String> places(List<ContentValues> wires) {
        Set<String> result = new TreeSet<>();
        for (ContentValues wire : wires) {
            if (addressKnown(s(wire, "from_point"))) result.add(place(s(wire, "from_place")));
            if (addressKnown(s(wire, "to_point"))) result.add(place(s(wire, "to_place")));
        }
        result.remove("");
        return result;
    }

    static List<Row> rows(List<ContentValues> wires, String cabinetPlace, Predicate<ContentValues> editedLength,
                          Function<ContentValues, String> previous) {
        List<Row> result = new ArrayList<>();
        for (ContentValues wire : wires) {
            Group group = group(wire, cabinetPlace);
            if (group != null) result.add(withLength(wire, group, editedLength, previous));
        }
        return result;
    }

    static Comparator<Row> comparator(Order order) {
        Comparator<Row> result = Comparator.comparing(row -> row.group);
        if (order != Order.TABLE) {
            Comparator<Long> lengthOrder = order == Order.SHORTEST ? Comparator.naturalOrder() : Comparator.reverseOrder();
            result = result.thenComparing(row -> row.mm, Comparator.nullsLast(lengthOrder));
        }
        return result.thenComparingLong(row -> Db.id(row.wire));
    }

    private static Group group(ContentValues wire, String cabinetPlace) {
        String placeA = place(s(wire, "from_place")), placeB = place(s(wire, "to_place"));
        if ((!placeA.isEmpty() && !cabinetPlace.equals(placeA))
                || (!placeB.isEmpty() && !cabinetPlace.equals(placeB))) return null;
        String from = s(wire, "from_point"), to = s(wire, "to_point");
        String pinA = s(wire, "from_pin"), pinB = s(wire, "to_pin");
        boolean fromKnown = addressKnown(from), toKnown = addressKnown(to);
        if (!fromKnown && !toKnown) return null;
        if (namedMarker(from) || namedMarker(to) || namedMarker(pinA) || namedMarker(pinB)) return null;
        if (!fromKnown || !toKnown || !addressKnown(pinA) || !addressKnown(pinB)) {
            String kind = s(wire, "kind");
            return Wiring.RESERVE.equals(kind) || Wiring.OPEN.equals(kind) ? null : Group.REVIEW;
        }
        if (placeA.isEmpty() || placeB.isEmpty()) return Group.REVIEW;

        int sideA = ConnectionOrder.group(from), sideB = ConnectionOrder.group(to);
        if (isConnector(sideA) || isConnector(sideB)) return Group.CONNECTORS;
        if (sideA == sideB) return sideA == ConnectionOrder.TERMINAL ? Group.TERMINALS : Group.DEVICES;
        return Group.TERMINALS_TO_DEVICES;
    }

    private static boolean isConnector(int group) {
        return group == ConnectionOrder.UD_CONNECTOR || group == ConnectionOrder.CONNECTOR;
    }

    private static boolean addressKnown(String value) {
        String text = Wiring.normPos(value);
        return Wiring.isRealPoint(text) && !text.startsWith("#")
                && text.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    private static boolean namedMarker(String value) {
        return Wiring.isMarker(value) && value.codePoints().anyMatch(Character::isLetter);
    }

    private static String place(String value) {
        String text = Wiring.upper(value);
        if (!addressKnown(text)) return "";
        return PLACE.matcher(text).matches() ? "+" + text : text;
    }

    private static Row withLength(ContentValues wire, Group group, Predicate<ContentValues> editedLength,
                                  Function<ContentValues, String> previous) {
        Long actual = lengthMm(s(wire, "measured_m"), true);
        if (actual != null) return lengthRow(wire, group, actual, "actual");
        String value = s(wire, "length").trim();
        boolean edited = editedLength.test(wire);
        boolean hasUnit = edited || FactoryRevision.hasLengthUnit(s(wire, "source_ref"));
        Long original = lengthMm(value, hasUnit);
        if (original != null) return lengthRow(wire, group, original, edited ? "corrected on-site" : "table");
        Long earlier = edited ? null : lengthMm(previous.apply(wire), true);
        if (earlier != null) return lengthRow(wire, group, earlier, "previously on \"Teams\"…");

        boolean unspecified = value.isEmpty() || ZERO.matcher(value).matches();
        String label = unspecified ? "Length not specified" : "Longness requires verification · " + WiresScreen.length(wire);
        return new Row(wire, group, null, label);
    }

    private static Long lengthMm(String raw, boolean defaultsToMetres) {
        String value = raw.trim().toLowerCase(Locale.ROOT);
        Matcher number = LENGTH.matcher(value);
        if (!number.matches()) return null;
        String unit = number.group(2);
        if (unit == null && !defaultsToMetres) return null;
        Long mm = FieldCheck.parseLengthMm(number.group(1) + (unit == null ? "" : unit), "m");
        return mm != null && mm > 0 ? mm : null;
    }

    private static Row lengthRow(ContentValues wire, Group group, long mm, String source) {
        String metres = BigDecimal.valueOf(mm, 3).stripTrailingZeros().toPlainString().replace('.', ',');
        return new Row(wire, group, mm, metres + " m · " + source);
    }
}
