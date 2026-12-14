package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.Callable;
import java.util.function.BiConsumer;

/** Only the main thread owns the modal window. A replacement activity joins the same file operation. */
final class OwnerFileJob<T> {
    private static OwnerFileJob<?> pending;
    private final String title;
    private final String failed;
    private final BiConsumer<MainActivity, T> done;
    private MainActivity owner;
    private AlertDialog progress;

    private OwnerFileJob(String title, String failed, BiConsumer<MainActivity, T> done) {
        this.title = title;
        this.failed = failed;
        this.done = done;
    }

    static <T> void start(MainActivity a, String title, String failed, Callable<T> work, BiConsumer<MainActivity, T> done) {
        if (pending != null) {
            a.toast("Wait until the previous file transaction is finished.");
            return;
        }
        OwnerFileJob<T> operation = new OwnerFileJob<>(title, failed, done);
        pending = operation;
        operation.show(a);
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                T result = work.call();
                main.post(() -> operation.finish(result, null));
            } catch (Exception e) {
                String error = e.getMessage() == null ? e.toString() : e.getMessage();
                main.post(() -> operation.finish(null, error));
            }
        }, "file-work").start();
    }

    static boolean attach(MainActivity a) {
        if (pending == null) return false;
        pending.show(a);
        return true;
    }

    static void detach(MainActivity a) {
        if (pending != null && pending.owner == a) pending.dismiss();
    }

    private void show(MainActivity activity) {
        dismiss();
        owner = activity;
        progress = new AlertDialog.Builder(activity).setMessage(title).setCancelable(false).show();
    }

    private void dismiss() {
        if (progress != null) progress.dismiss();
        progress = null;
        owner = null;
    }

    private void finish(T result, String error) {
        MainActivity a = owner;
        dismiss();
        pending = null;
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        if (error == null) done.accept(a, result);
        else a.alert(failed, error);
        // During rotation defer the first read until an import or restore has finished.
        if (a.root == null) a.openWorkspace(new android.os.Bundle());
    }
}
