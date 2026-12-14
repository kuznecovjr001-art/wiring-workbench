package ru.electromontazh.lite;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * The report for the master over the shop floor's network (docs/CABINET_PACKAGE_RU.md, «Отчёт мастеру и сводка»): the
 * same file as by USB, posted to the PC program's receiver (tools/pack/receive.py). Only a build with the network
 * permission (`-PlanExchange`, after the IT department's approval) can send; the ordinary APK stays offline and shows
 * no network item. The address is the engineer's setting; nothing is ever sent by itself.
 */
final class MasterLink {
    static final String PREF = "master_url";

    private MasterLink() {}

    /** This build may use the network (the permission is in its manifest). */
    static boolean available(Context c) {
        return c.checkPermission(Manifest.permission.INTERNET, android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED;
    }

    static String address(Context c) { return Theme.prefs(c).getString(PREF, ""); }

    /** «http://10.0.0.5:8765» as the engineer typed it, without the path; null when it is not an http address with a host. */
    static String normalize(String typed) {
        String t = typed == null ? "" : typed.trim();
        if (t.isEmpty()) return null;
        if (!t.contains("://")) t = "http://" + t;
        try {
            URL u = new URL(t);
            if (!"http".equals(u.getProtocol()) || u.getHost().isEmpty()) return null;
            return "http://" + u.getHost() + (u.getPort() < 0 ? ":8765" : ":" + u.getPort());
        } catch (IOException e) { return null; }
    }

    /** Posts the report; returns the receiver's answer, or throws with what went wrong (in the fitter's words). */
    static String send(String address, String json) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(address + "/report").openConnection();
        h.setConnectTimeout(5000); h.setReadTimeout(10000); h.setDoOutput(true); h.setRequestMethod("POST");
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        h.setFixedLengthStreamingMode(body.length);
        try {
            try (OutputStream out = h.getOutputStream()) { out.write(body); }
            int code = h.getResponseCode();
            String answer = read(code < 400 ? h.getInputStream() : h.getErrorStream());
            if (code != 200) throw new IOException("The master's program didn't take the report: " + (answer.isEmpty() ? "code " + code : answer));
            return answer;
        } catch (java.net.ConnectException | java.net.SocketTimeoutException | java.net.UnknownHostException e) {
            throw new IOException("No connection to the master's program at the address " + address + ". Check the network and that the reports are on the PC.");
        } finally { h.disconnect(); }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[4096]; int n; long total = 0;
            while ((n = s.read(b)) > 0 && (total += n) < 64 << 10) out.write(b, 0, n);
            return out.toString("UTF-8").trim();
        }
    }
}
