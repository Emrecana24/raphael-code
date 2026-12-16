package com.raphael.app.codespaces;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Codespace portunu telefondan, sadece PAT ile "public" yapar.
 *
 * Dayanak (GitHub CLI + microsoft/dev-tunnels kaynak kodu): `gh codespace ports visibility` REST degil,
 * dev-tunnels servisini kullanir:
 *   1) GET api.github.com/user/codespaces/{ad}?internal=true&refresh=true
 *        -> connection.tunnelProperties { tunnelId, clusterId, serviceUri, managePortsAccessToken }
 *   2) PUT https://{clusterId}.rel.tunnels.api.visualstudio.com/tunnels/{tunnelId}/ports/{port}?api-version=...
 *        Authorization: Tunnel {managePortsAccessToken}
 *        govde: accessControl.entries = [{type:"Anonymous", subjects:[], scopes:["connect"]}]
 * Codespace icinde hicbir sey calismasi gerekmez; kapanip acilinca (port tekrar private olur) her baglanista yeniden uygulanir.
 */
public final class CsTunnel {
    private CsTunnel() {}

    public static final String API_VER = "2023-09-27-preview";
    /** Testlerde degistirilebilir. */
    static String GH_API = "https://api.github.com";

    public static class Res {
        public boolean ok;
        public boolean changed;
        public String msg = "";
        public String log = "";
        @Override public String toString() { return (ok ? "OK: " : "HATA: ") + msg; }
    }

    private static class Http {
        int code = -1; String body = ""; String err = "";
    }

    private static Http call(String method, String url, String auth, String ifNoneMatch, String body, boolean userAgent) {
        Http r = new Http();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            if (auth != null) c.setRequestProperty("Authorization", auth);
            c.setRequestProperty("Accept", "application/json");
            if (userAgent) c.setRequestProperty("User-Agent", "Raphael-Android/10");
            if (ifNoneMatch != null) c.setRequestProperty("If-None-Match", ifNoneMatch);
            if (body != null) {
                byte[] b = body.getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
                c.setFixedLengthStreamingMode(b.length);
                OutputStream os = c.getOutputStream(); os.write(b); os.close();
            }
            r.code = c.getResponseCode();
            InputStream is = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (is != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
                while ((n = is.read(buf)) > 0 && bo.size() < 400000) bo.write(buf, 0, n);
                is.close(); r.body = bo.toString("UTF-8");
            }
        } catch (Exception e) {
            r.err = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
        } finally { if (c != null) c.disconnect(); }
        return r;
    }

    private static String clip(String s) { if (s == null) return ""; s = s.replace('\n', ' '); return s.length() > 220 ? s.substring(0, 220) + "..." : s; }

    /** serviceUri + clusterId -> https://{cluster}.rel.tunnels.api.visualstudio.com (dev-tunnels Go SDK ile ayni mantik) */
    static String baseUrl(String serviceUri, String clusterId) {
        String su = serviceUri == null ? "" : serviceUri.trim();
        if (su.isEmpty()) su = "https://global.rel.tunnels.api.visualstudio.com/";
        try {
            URL u = new URL(su);
            String host = u.getHost();
            if (clusterId != null && !clusterId.isEmpty() && !host.startsWith(clusterId + ".")) {
                if (host.startsWith("global.")) host = host.substring("global.".length());
                host = clusterId + "." + host;
            }
            String port = u.getPort() > 0 ? ":" + u.getPort() : "";
            return u.getProtocol() + "://" + host + port;
        } catch (Exception e) { return "https://global.rel.tunnels.api.visualstudio.com"; }
    }

    private static boolean isPublic(JSONObject portObj) {
        if (portObj == null) return false;
        JSONObject ac = portObj.optJSONObject("accessControl");
        if (ac == null) return false;
        JSONArray en = ac.optJSONArray("entries");
        if (en == null) return false;
        for (int i = 0; i < en.length(); i++) {
            JSONObject e = en.optJSONObject(i);
            if (e == null) continue;
            if (!"Anonymous".equalsIgnoreCase(e.optString("type"))) continue;
            if (e.optBoolean("isDeny", false)) continue;
            JSONArray sc = e.optJSONArray("scopes");
            if (sc == null) continue;
            for (int k = 0; k < sc.length(); k++) if ("connect".equalsIgnoreCase(sc.optString(k))) return true;
        }
        return false;
    }

    /** Bloklar; arka plan thread'inden cagir. */
    public static Res ensurePublic(String pat, String csName, int port) {
        Res res = new Res();
        StringBuilder lg = new StringBuilder();
        try {
            if (pat == null || pat.isEmpty()) { res.msg = "PAT yok"; return res; }
            // 1) tunnelProperties
            String gurl = GH_API + "/user/codespaces/" + csName + "?internal=true&refresh=true";
            Http g = call("GET", gurl, "Bearer " + pat, null, null, true);
            lg.append("codespace:").append(g.code).append(' ');
            if (g.code == 401 || g.code == 403) { res.msg = "PAT yetkisiz (codespace izni gerekli) HTTP " + g.code; res.log = lg.toString(); return res; }
            if (g.code == 404) { res.msg = "Codespace bulunamadi (silinmis olabilir)"; res.log = lg.toString(); return res; }
            if (g.code != 200) { res.msg = "Codespace bilgisi alinamadi: " + (g.err.isEmpty() ? "HTTP " + g.code + " " + clip(g.body) : g.err); res.log = lg.toString(); return res; }
            JSONObject cs = new JSONObject(g.body);
            JSONObject conn = cs.optJSONObject("connection");
            JSONObject tp = conn == null ? null : conn.optJSONObject("tunnelProperties");
            if (tp == null) { res.msg = "tunnelProperties yok (makine henuz hazir degil olabilir)"; res.log = lg.toString(); return res; }
            String tunnelId = tp.optString("tunnelId"), clusterId = tp.optString("clusterId"), svc = tp.optString("serviceUri");
            String tok = tp.optString("managePortsAccessToken");
            if (tunnelId.isEmpty() || tok.isEmpty()) { res.msg = "tunnel bilgisi eksik (tunnelId/managePortsAccessToken)"; res.log = lg.toString(); return res; }
            String base = baseUrl(svc, clusterId);
            String auth = "Tunnel " + tok;
            lg.append("base:").append(base).append(' ');

            // 2) yol varyantlari: Go SDK "/tunnels/..", C# SDK "/api/v1/tunnels/.."
            String[] roots = { "/tunnels/", "/api/v1/tunnels/" };
            String[] qs = { "?includePorts=true&api-version=" + API_VER, "?api-version=" + API_VER };
            java.util.ArrayList<String> cands = new java.util.ArrayList<>();
            for (String root : roots) for (String q : qs) cands.add(base + root + tunnelId + "/ports/" + port + q);

            String portUrl = null; JSONObject existing = null; String lastErr = "";
            for (String u : cands) {
                Http h = call("GET", u, auth, null, null, true);
                lg.append("get:").append(h.code).append(' ');
                if (h.code == 401 || h.code == 403) { res.msg = "Tunnel token reddedildi HTTP " + h.code; res.log = lg.toString(); return res; }
                if (h.code == 200) { try { existing = new JSONObject(h.body); portUrl = u; } catch (Exception ignore) {} break; }
                if (!h.err.isEmpty()) lastErr = h.err;
            }
            if (existing != null && isPublic(existing)) { res.ok = true; res.msg = "Port " + port + " zaten public"; res.log = lg.toString(); return res; }

            // 3) govde
            JSONObject body = new JSONObject();
            body.put("portNumber", port);
            body.put("protocol", existing != null && !existing.optString("protocol").isEmpty() ? existing.optString("protocol") : "http");
            JSONArray labels = existing != null && existing.optJSONArray("labels") != null ? existing.optJSONArray("labels") : new JSONArray().put("UserForwardedPort");
            body.put("labels", labels);
            if (!clusterId.isEmpty()) body.put("clusterId", clusterId);
            body.put("tunnelId", tunnelId);
            JSONArray entries = new JSONArray();
            entries.put(new JSONObject().put("type", "Anonymous").put("subjects", new JSONArray()).put("scopes", new JSONArray().put("connect")));
            body.put("accessControl", new JSONObject().put("entries", entries));

            // 4) yoksa olustur (If-None-Match:*), varsa upsert; yol varyantlarini sirayla dene
            java.util.List<String> order = portUrl != null ? java.util.Collections.singletonList(portUrl) : cands;
            boolean wrote = false;
            for (String u : order) {
                Http put = call("PUT", u, auth, existing == null ? "*" : null, body.toString(), true);
                lg.append("put:").append(put.code).append(' ');
                if (put.code == 409 || put.code == 412) put = call("PUT", u, auth, null, body.toString(), true);
                if (put.code >= 200 && put.code < 300) { portUrl = u; wrote = true; break; }
                if (put.code == 401 || put.code == 403) { res.msg = "Port yazma reddedildi HTTP " + put.code + " " + clip(put.body); res.log = lg.toString(); return res; }
                lastErr = put.err.isEmpty() ? "HTTP " + put.code + " " + clip(put.body) : put.err;
            }
            if (!wrote) { res.msg = "Port public yapilamadi: " + lastErr; res.log = lg.toString(); return res; }

            // 5) dogrula; olmadiysa sil + yeniden olustur (gh ayni yolu izler)
            Http v = call("GET", portUrl, auth, null, null, true);
            boolean pub = false;
            try { pub = v.code == 200 && isPublic(new JSONObject(v.body)); } catch (Exception ignore) {}
            lg.append("verify:").append(pub).append(' ');
            if (!pub) {
                Http d = call("DELETE", portUrl, auth, null, null, true);
                lg.append("del:").append(d.code).append(' ');
                Http p2 = call("PUT", portUrl, auth, "*", body.toString(), true);
                lg.append("put2:").append(p2.code).append(' ');
                Http v2 = call("GET", portUrl, auth, null, null, true);
                try { pub = v2.code == 200 && isPublic(new JSONObject(v2.body)); } catch (Exception ignore) {}
                lg.append("verify2:").append(pub).append(' ');
            }
            res.ok = pub; res.changed = pub;
            res.msg = pub ? "Port " + port + " public yapildi" : "Port kuruldu ama public dogrulanamadi (kurum politikasi engelliyor olabilir)";
        } catch (Exception e) {
            res.msg = "Beklenmeyen hata: " + e.getClass().getSimpleName() + " " + e.getMessage();
        }
        res.log = lg.toString();
        return res;
    }
}
