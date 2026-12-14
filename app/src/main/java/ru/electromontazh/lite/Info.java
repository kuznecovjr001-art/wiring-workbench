package ru.electromontazh.lite;

import android.widget.LinearLayout;

/** Author's rights, terms of use and the built-in operator manual. */
final class Info {
    private Info() {}

    static final String AUTHOR = "Ilya Mikhailovich Pakhmutov";
    static final String AUTHOR_ROLE = "Author";
    static final String COPYRIGHT = "© 2026 " + AUTHOR;

    static final String[] TERMS = {
            "The application is distributed under the Apache License, Version 2.0.",
            "The bundled project is fictional. Use your approved wiring and assembly documents for real work.",
            "The application operates offline. Records stay on the device until you export them."
    };

    static void renderAbout(MainActivity a) {
        a.title(a.content, "About and license");
        LinearLayout c = a.card(a.content);
        c.addView(a.text("Electromontazh · Electrical Assembly", 17, MainActivity.INK, true));
        a.label(c, "Version " + version(a) + " · database schema " + Db.VERSION);
        a.space(c, 6);
        c.addView(a.text(COPYRIGHT, 15, MainActivity.INK, true));
        a.caption(a.content, "Use");
        LinearLayout t = a.card(a.content);
        for (int i = 0; i < TERMS.length; i++) { t.addView(a.text((i + 1) + ". " + TERMS[i], 14, MainActivity.INK, false)); a.space(t, 6); }
        a.label(a.content, "The app includes IBM Plex, Tabler Icons, and OSIFont. Read the notices packaged with the source.");
    }

    static String notice() {
        StringBuilder b = new StringBuilder(COPYRIGHT).append("\n\n");
        for (int i = 0; i < TERMS.length; i++) b.append(i + 1).append(". ").append(TERMS[i]).append("\n\n");
        return b.append("See Menu → About and license.").toString();
    }

    static String version(MainActivity a) {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return ""; }
    }

    private static final String[][] HELP = {
            {"Getting started", "Choose New cabinet, select a type and revision, and enter a serial number. Each cabinet tracks its own progress. Try the Training Control Cabinet to explore the workflow."},
            {"Cabinet dashboard", "Tap the cabinet name in the header to open its dashboard. Continue takes you to the next unfinished task in the assembly sequence."},
            {"Workspace tabs", "Use Assembly to track installation, Wiring to work by connector or device, 3D model to locate items, and Labeling for print jobs and the equipment passport."},
            {"Connector card", "Conductors lists both ends with their wire identifiers. Contacts shows the connector diagram. Parts lists the bill of materials. Open 3D to locate the connector."},
            {"Contacts", "Contacts appear on the left, their far ends on the right, and conductor IDs on the connecting lines. Tap a contact to record its progress. Tap a row to open the far end. ✓ means connected and ○ means pending. Dashed lines indicate shields, spare conductors or open ends."},
            {"Wire-by-wire connection", "Open Wire-by-wire connection from a connector or from Wiring. Each card shows both endpoints, termination and label. Mark the completed end, or choose Skip to move it to the end of the queue."},
            {"3D model", "Tap a part in the 3D model to identify it. Press and hold for Hide, Isolate and Show all. Open the 2D layout to browse cabinet zones. Use the source documentation for installation instructions."},
            {"Progress and undo", "Record wire ends, spare marker sleeves, equipment and subassemblies independently. Use Undo above the tabs to reverse the last action."},
            {"Assembly progress", "Progress is the share of recorded tasks, rounded down. The dash means the location has no defined work. Use cabinet acceptance to review verification and sign-off separately."},
            {"Wire labels", "Create a label job from a connector or from Labeling. Choose the sleeve, its diameter, length, cut and copy count. Open the print queue to print or export CSV. Confirm the result after printing."},
            {"Notes", "Press and hold a contact or open ⋮ on a conductor to record a note with the observed value. Press and hold a part to record a discrepancy. Open Notes from the cabinet dashboard to review local records."},
            {"Engineering mode", "Enable Engineering mode in Settings to open source verification, the process route, diagrams, imports, backups and the activity log. Automatic backups run every six hours and before imports."},
            {"Display and controls", "Choose a system, light or dark theme. Enable Keep screen on or use Glove mode for larger touch targets."}
    };

    static void renderHelp(MainActivity a) {
        a.title(a.content, "Quick start");
        for (String[] h : HELP) {
            LinearLayout c = a.card(a.content);
            c.addView(a.text(h[0], 16, MainActivity.INK, true));
            a.space(c, 4);
            c.addView(a.text(h[1], 14, MainActivity.INK, false));
        }
    }
}
