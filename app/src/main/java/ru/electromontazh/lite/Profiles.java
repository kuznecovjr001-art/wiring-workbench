package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Local performer profiles of this tablet (owner task 26.10.2026: «кто/что/когда»): names only, no passwords — the
 * tablet is shared at the cabinet. The current one is written into every mark, undo and remark; it is the same name
 * the verification forms already remembered (preference «inspector»).
 */
final class Profiles {
    private Profiles() { }

    static String current(Context c) { return Theme.prefs(c).getString("inspector", "").trim(); }

    static List<String> all(Context c) {
        List<String> out = new ArrayList<>();
        for (String n : Theme.prefs(c).getString("performers", "").split("\n")) if (!n.trim().isEmpty() && !out.contains(n.trim())) out.add(n.trim());
        String now = current(c);
        if (!now.isEmpty() && !out.contains(now)) out.add(0, now);
        return out;
    }

    /** Makes {@code name} the current performer (added to the list once); an empty name clears it. */
    static void choose(MainActivity a, String name) {
        String n = name == null ? "" : name.trim();
        List<String> list = all(a);
        if (!n.isEmpty() && !list.contains(n)) list.add(n);
        Theme.prefs(a).edit().putString("inspector", n).putString("performers", String.join("\n", list)).commit();
        a.db.actor = n;
    }

    static void pick(MainActivity a) {
        List<String> names = all(a);
        List<String> items = new ArrayList<>(names);
        items.add("Add an technician…");
        a.sheet(new AlertDialog.Builder(a).setTitle("Who works on a tablet")
                .setItems(items.toArray(new String[0]), (d, i) -> {
                    if (i < names.size()) { choose(a, names.get(i)); a.render(); return; }
                    LinearLayout f = a.form();
                    EditText name = a.field(f, "Name of E. O.", "", false, false);
                    AlertDialog dialog = new AlertDialog.Builder(a).setTitle("New technician").setView(f)
                            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
                    dialog.setOnShowListener(x -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                        if (MainActivity.str(name).isEmpty()) { name.setError("Enter name"); return; }
                        choose(a, MainActivity.str(name)); dialog.dismiss(); a.render();
                    }));
                    a.sheet(dialog);
                }).setNegativeButton("Close", null));
    }

}
