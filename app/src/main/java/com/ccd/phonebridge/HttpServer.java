package com.ccd.phonebridge;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * No-dependency HTTP server exposing the same API shape as the ADB bridge
 * (/api/info, /api/screen.png, /api/ui, /api/tap, ...), backed by the on-device
 * AccessibilityService and MediaProjection. Every /api/* call needs the token.
 */
public class HttpServer {

    private final int port;
    private final String token;
    private final Context ctx;
    private final ScreenCapture capture;

    private ServerSocket server;
    private volatile boolean running;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private Thread acceptThread;

    public HttpServer(int port, String token, Context ctx, ScreenCapture capture) {
        this.port = port;
        this.token = token;
        this.ctx = ctx.getApplicationContext();
        this.capture = capture;
    }

    public void start() throws IOException {
        server = new ServerSocket(port);
        running = true;
        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket s = server.accept();
                    pool.submit(() -> handle(s));
                } catch (IOException e) {
                    if (running) try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                }
            }
        }, "phonebridge-accept");
        acceptThread.start();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        pool.shutdownNow();
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(200000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            // Parse request line + headers
            StringBuilder head = new StringBuilder();
            int b, prevN = 0;
            // read header bytes manually to preserve body stream
            int state = 0; // count consecutive \r\n\r\n
            ArrayList<Byte> hb = new ArrayList<>();
            while ((b = in.read()) != -1) {
                hb.add((byte) b);
                if (b == '\n' && state == 1) break;
                if (b == '\n') state = 1;
                else if (b == '\r') { /* keep */ }
                else state = 0;
                // detect end of headers: look for \r\n\r\n
                int n = hb.size();
                if (n >= 4 && hb.get(n-1) == '\n' && hb.get(n-2) == '\r'
                        && hb.get(n-3) == '\n' && hb.get(n-4) == '\r') break;
            }
            byte[] hbytes = new byte[hb.size()];
            for (int i = 0; i < hb.size(); i++) hbytes[i] = hb.get(i);
            String header = new String(hbytes, StandardCharsets.UTF_8);
            String[] lines = header.split("\r\n");
            if (lines.length == 0) { s.close(); return; }
            String[] rl = lines[0].split(" ");
            if (rl.length < 2) { s.close(); return; }
            String method = rl[0];
            String fullPath = rl[1];
            String path = fullPath;
            String query = "";
            int q = fullPath.indexOf('?');
            if (q >= 0) { path = fullPath.substring(0, q); query = fullPath.substring(q + 1); }

            int contentLength = 0;
            String hdrToken = null;
            for (int i = 1; i < lines.length; i++) {
                String ln = lines[i];
                int c = ln.indexOf(':');
                if (c < 0) continue;
                String k = ln.substring(0, c).trim().toLowerCase();
                String v = ln.substring(c + 1).trim();
                if (k.equals("content-length")) { try { contentLength = Integer.parseInt(v); } catch (Exception ignored) {} }
                else if (k.equals("x-agent-token")) hdrToken = v;
            }
            byte[] body = new byte[contentLength];
            int off = 0;
            while (off < contentLength) {
                int r = in.read(body, off, contentLength - off);
                if (r < 0) break;
                off += r;
            }

            // health is open; everything else needs the token
            if (path.equals("/api/health") || path.equals("/health")) {
                JSONObject o = new JSONObject();
                o.put("ok", true);
                o.put("control", ControlService.isReady());
                o.put("screen", capture != null && capture.isActive());
                o.put("version", BuildInfo.VERSION);
                writeJson(out, 200, o.toString());
                s.close();
                return;
            }

            String qToken = paramOf(query, "token");
            String given = hdrToken != null ? hdrToken : qToken;
            if (token != null && !token.isEmpty() && !token.equals(given)) {
                writeJson(out, 401, "{\"error\":\"unauthorized\"}");
                s.close();
                return;
            }

            route(method, path, query, body, out);
            s.close();
        } catch (Exception e) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    private void route(String method, String path, String query, byte[] body, OutputStream out) throws Exception {
        ControlService cs = ControlService.get();
        JSONObject in = parseBody(body);

        switch (path) {
            case "/api/info": {
                if (cs == null) { writeJson(out, 503, err("accessibility not enabled")); return; }
                writeJson(out, 200, cs.info().toString());
                return;
            }
            case "/api/ui": {
                if (cs == null) { writeJson(out, 503, err("accessibility not enabled")); return; }
                writeJson(out, 200, cs.uiDump().toString());
                return;
            }
            case "/api/screen.png": {
                if (capture == null || !capture.isActive()) { writeJson(out, 503, err("screen sharing not started")); return; }
                byte[] png = capture.latestPng();
                if (png == null) { writeJson(out, 503, err("no frame")); return; }
                writeBytes(out, 200, "image/png", png);
                return;
            }
            case "/api/tap": {
                if (cs == null) { writeJson(out, 503, err("accessibility not enabled")); return; }
                int[] pt = pointFrom(cs, in);
                if (pt == null) { writeJson(out, 400, err("no target")); return; }
                writeJson(out, 200, ok(cs.tap(pt[0], pt[1])));
                return;
            }
            case "/api/longpress": {
                if (cs == null) { writeJson(out, 503, err("accessibility not enabled")); return; }
                int[] pt = pointFrom(cs, in);
                if (pt == null) { writeJson(out, 400, err("no target")); return; }
                writeJson(out, 200, ok(cs.longPress(pt[0], pt[1], in.optInt("ms", 600))));
                return;
            }
            case "/api/swipe": {
                if (cs == null) { writeJson(out, 503, err("accessibility not enabled")); return; }
                int[] sp = swipeFrom(cs, in);
                if (sp == null) { writeJson(out, 400, err("bad swipe")); return; }
                writeJson(out, 200, ok(cs.swipe(sp[0], sp[1], sp[2], sp[3], sp[4])));
                return;
            }
            case "/api/text": {
                if (cs == null) { writeJson(out, 503, err("accessibility not enabled")); return; }
                writeJson(out, 200, ok(cs.setText(in.optString("text", ""))));
                return;
            }
            case "/api/key": {
                if (cs == null) { writeJson(out, 503, err("accessibility not enabled")); return; }
                writeJson(out, 200, ok(cs.key(in.optString("key", ""))));
                return;
            }
            case "/api/apps": {
                writeJson(out, 200, apps().toString());
                return;
            }
            case "/api/launch": {
                String pkg = in.optString("pkg", "");
                Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (i == null) { writeJson(out, 404, err("no launch intent")); return; }
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                writeJson(out, 200, ok(true));
                return;
            }
            case "/api/open": {
                String url = in.optString("url", "");
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                writeJson(out, 200, ok(true));
                return;
            }
            default:
                writeJson(out, 404, err("not found"));
        }
    }

    // ---- helpers -------------------------------------------------------------

    private int[] pointFrom(ControlService cs, JSONObject in) {
        if (in.has("x") && in.has("y")) return new int[]{in.optInt("x"), in.optInt("y")};
        if (in.has("i")) return cs.resolve(in.optInt("i"), null);
        if (in.has("text")) return cs.resolve(-1, in.optString("text"));
        return null;
    }

    private int[] swipeFrom(ControlService cs, JSONObject in) {
        if (in.has("x1")) {
            return new int[]{in.optInt("x1"), in.optInt("y1"), in.optInt("x2"), in.optInt("y2"), in.optInt("ms", 300)};
        }
        String dir = in.optString("dir", "");
        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int w = dm.widthPixels, h = dm.heightPixels;
        int cx = w / 2, cy = h / 2;
        int dx = w / 3, dy = h / 3;
        switch (dir) {
            case "up":    return new int[]{cx, cy + dy, cx, cy - dy, 300};
            case "down":  return new int[]{cx, cy - dy, cx, cy + dy, 300};
            case "left":  return new int[]{cx + dx, cy, cx - dx, cy, 300};
            case "right": return new int[]{cx - dx, cy, cx + dx, cy, 300};
            default: return null;
        }
    }

    private JSONArray apps() throws Exception {
        JSONArray arr = new JSONArray();
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
        for (ResolveInfo ri : ris) {
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            JSONObject o = new JSONObject();
            o.put("pkg", ai.packageName);
            o.put("label", String.valueOf(pm.getApplicationLabel(ai)));
            arr.put(o);
        }
        return arr;
    }

    private JSONObject parseBody(byte[] body) {
        if (body == null || body.length == 0) return new JSONObject();
        try { return new JSONObject(new String(body, StandardCharsets.UTF_8)); }
        catch (Exception e) { return new JSONObject(); }
    }

    private String paramOf(String query, String key) {
        if (query == null || query.isEmpty()) return null;
        for (String kv : query.split("&")) {
            int e = kv.indexOf('=');
            String k = e < 0 ? kv : kv.substring(0, e);
            if (k.equals(key)) {
                String v = e < 0 ? "" : kv.substring(e + 1);
                try { return java.net.URLDecoder.decode(v, "UTF-8"); } catch (Exception ex) { return v; }
            }
        }
        return null;
    }

    private String ok(boolean b) { return "{\"ok\":" + b + "}"; }
    private String err(String m) { return "{\"error\":\"" + m.replace("\"", "'") + "\"}"; }

    private void writeJson(OutputStream out, int status, String json) throws IOException {
        writeBytes(out, status, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    private void writeBytes(OutputStream out, int status, String contentType, byte[] body) throws IOException {
        String reason = status == 200 ? "OK" : status == 404 ? "Not Found" : status == 401 ? "Unauthorized" : status == 503 ? "Service Unavailable" : "Error";
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
        h.append("Content-Type: ").append(contentType).append("\r\n");
        h.append("Content-Length: ").append(body.length).append("\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }
}
