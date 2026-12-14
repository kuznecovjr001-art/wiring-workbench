package org.wiringworkbench.android;

import java.text.Collator;
import java.util.Comparator;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.regex.Pattern;

enum ConnectionOrder {
    TABLE("Table order"), NUMBER("Contact number"), LETTERS("Alphabetical");

    // Keep the saved group IDs from previous versions, with UD.X as the default group.
    static final int UD_CONNECTOR = 0, TERMINAL = 1, EQUIPMENT = 2, CONNECTOR = 3;
    static final int[] GROUP_ORDER = {UD_CONNECTOR, CONNECTOR, TERMINAL, EQUIPMENT};
    static final String[] GROUP_LABELS = {"Rack connectors", "Terminal blocks", "Equipment", "Connectors"};
    private static final String NUMBERED_X = "X\\d+[A-ZА-Я]?(?=$|[.\\-/_])";
    private static final Pattern UD_X = Pattern.compile("^UD\\." + NUMBERED_X);
    private static final Pattern XT = Pattern.compile("(?:^|[.\\-/])XT");
    private static final Pattern X = Pattern.compile("(?:^|[.\\-/])" + NUMBERED_X);

    final String label;
    ConnectionOrder(String label) { this.label = label; }
    static ConnectionOrder stored(String name,ConnectionOrder fallback) {
        for(ConnectionOrder value:values()) if(value.name().equals(name))return value;
        return fallback;
    }

    static int group(String code) {
        String symbol = Wiring.normPos(code).replace('Х', 'X').replace('Т', 'T');
        if (XT.matcher(symbol).find()) return TERMINAL;
        if (UD_X.matcher(symbol).find()) return UD_CONNECTOR;
        return X.matcher(symbol).find() ? CONNECTOR : EQUIPMENT;
    }

    static String[][] groups() {
        String[][] options = new String[GROUP_ORDER.length][2];
        for (int i = 0; i < options.length; i++) {
            int group = GROUP_ORDER[i];
            options[i] = new String[]{Integer.toString(group), GROUP_LABELS[group]};
        }
        return options;
    }

    <T> Comparator<T> comparator(ToLongFunction<T> row, Function<T, String> contact) {
        Comparator<T> table = Comparator.comparingLong(row);
        if (this == TABLE) return table;
        Collator alphabet = Collator.getInstance(Locale.forLanguageTag("ru"));
        alphabet.setStrength(Collator.PRIMARY);
        return ((Comparator<T>) (a, b) -> {
            String x = contact.apply(a), y = contact.apply(b);
            if (x.isEmpty() != y.isEmpty()) return x.isEmpty() ? 1 : -1;
            return this == NUMBER ? Wiring.natCompare(x, y) : alphabet.compare(x, y);
        }).thenComparing(table);
    }
}
