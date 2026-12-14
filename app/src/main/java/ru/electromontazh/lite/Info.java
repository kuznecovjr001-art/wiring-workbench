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
            "The bundled wiring and enclosure are fictional training examples. Use approved drawings and instructions for actual assembly.",
            "This edition works offline. Imports stay on this device. Backups and exports can include your data; share them only with authorized recipients."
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
            {"Workspace tabs", "Use Assembly to track installation, Wiring to work by connector or device, 3D model to explore the enclosure, and Labeling for print jobs and the equipment passport."},
            {"Connector card", "Conductors lists both ends with their wire identifiers. Contacts shows the connector diagram. Parts lists the bill of materials. A compatible local model package is needed to display the connector in 3D."},
            {"Contacts", "Contacts appear on the left, their far ends on the right, and conductor IDs on the connecting lines. Tap a contact to record its progress. Tap a row to open the far end. ✓ means connected and ○ means pending. Dashed lines indicate shields, spare conductors or open ends."},
            {"Wire-by-wire connection", "Open Wire-by-wire connection from a connector or from Wiring. Each card shows both endpoints, termination and label. Mark the completed end, or choose Skip to move it to the end of the queue."},
            {"3D model", "Rotate the fictional enclosure and inspect its structure. Open the 2D layout to browse the training devices by zone. Import a compatible local model to link its geometry to cabinet items."},
            {"Progress and undo", "Record wire ends, spare marker sleeves, equipment and subassemblies independently. Use Undo above the tabs to reverse the last action."},
            {"Assembly progress", "Progress is the share of recorded tasks, rounded down. The dash means the location has no defined work. Use cabinet acceptance to review verification and sign-off separately."},
            {"Wire labels", "Create a label job from a connector or from Labeling. Choose the sleeve, its diameter, length, cut and copy count. Preview the job before exporting CSV. Direct USB printing requires a compatible printer and a successful hardware check. Confirm the result after printing."},
            {"Notes", "Press and hold a contact or open ⋮ on a conductor to record a note with the observed value. Press and hold a part to record a discrepancy. Open Notes from the cabinet dashboard to review local records."},
            {"Engineering mode", "Enable Engineering mode in Application settings. With a cabinet open, choose Menu → More for imports, exports and backups. Choose Engineering tools for verification and process views."},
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
