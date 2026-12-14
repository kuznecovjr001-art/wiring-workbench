package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

/** A single marker is independent of the unsaved stock, copies and template on the job form. */
final class MarkerEditor {
    private static final String STATE = "markerEditor";
    private final ContentValues job, item;
    private final String cabinetKey;
    private final EditText input;
    private final AlertDialog dialog;

    static void open(MainActivity a, ContentValues job, ContentValues item) {
        if (a.markerEditor == null && canEdit(a, job, item))
            a.markerEditor = new MarkerEditor(a, job, item, null);
    }

    private static boolean canEdit(MainActivity a, ContentValues job, ContentValues item) {
        return a.mayOperate() && "printJob".equals(a.page) && job != null && item != null
                && a.printJob == Db.id(job) && Long.valueOf(a.cabinet).equals(job.getAsLong("cabinet_id"))
                && Long.valueOf(a.printJob).equals(item.getAsLong("job_id"))
                && Printing.DRAFT.equals(Db.s(job, "status")) && "pending".equals(Db.s(item, "status"));
    }

    private MarkerEditor(MainActivity a, ContentValues shown, ContentValues marker, Bundle state) {
        job = new ContentValues(shown);
        item = new ContentValues(marker);
        cabinetKey = a.shownCabinetIdentity;
        LinearLayout form = a.form();
        String title = "Edit marker " + Db.s(item, "sort_order");
        input = a.field(form, "Marker text", state == null ? Db.s(item, "text") : state.getString("text", ""), false, true);
        input.setInputType(input.getInputType() | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setContentDescription("Marker text");
        a.label(form, "Up to 3 lines and 256 characters. Custom text stays when you change the template. The wire record will not change.");
        dialog = a.sheet(new AlertDialog.Builder(a).setTitle(title).setView(a.scroll(form))
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null));
        dialog.setOnDismissListener(ignored -> { if (a.markerEditor == this) a.markerEditor = null; });
        input.requestFocus();
        input.setSelection(state == null ? input.length() : Math.max(0, Math.min(input.length(), state.getInt("cursor"))));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (a.markerEditor != this || !dialog.isShowing() || a.isFinishing() || a.isDestroyed()) return;
            if (!canEdit(a, job, item)) {
                dialog.dismiss();
                a.render();
                return;
            }
            try {
                ContentValues changed = Printing.editMarker(a.db, job, item, cabinetKey, input.getText().toString());
                a.printForm.markerSaved(changed);
            } catch (IllegalStateException | IllegalArgumentException e) {
                input.setError(e.getMessage());
                return;
            } catch (SQLiteException e) {
                input.setError("Could not save this marker. Check the job and available storage.");
                return;
            }
            dialog.dismiss();
            a.render();
        });
    }

    void saveState(Bundle saved) {
        if (!dialog.isShowing()) return;
        Bundle state = new Bundle();
        state.putString("cabinetKey", cabinetKey);
        state.putParcelable("job", job);
        state.putParcelable("item", item);
        state.putString("text", input.getText().toString());
        state.putInt("cursor", input.getSelectionStart());
        saved.putBundle(STATE, state);
    }

    static void restore(MainActivity a, Bundle saved) {
        Bundle state = saved == null ? null : saved.getBundle(STATE);
        if (state == null || a.markerEditor != null) return;
        ContentValues job = state.getParcelable("job"), item = state.getParcelable("item");
        if (!canEdit(a, job, item) || !state.getString("cabinetKey", "").equals(a.shownCabinetIdentity)) return;
        if (!job.equals(a.db.one("print_jobs", Db.id(job))) || !item.equals(a.db.one("print_items", Db.id(item)))) {
            a.toast("The job changed. Review the current markers.");
            return;
        }
        a.markerEditor = new MarkerEditor(a, job, item, state);
    }

    void close() {
        dialog.setOnDismissListener(null);
        dialog.dismiss();
    }
}
