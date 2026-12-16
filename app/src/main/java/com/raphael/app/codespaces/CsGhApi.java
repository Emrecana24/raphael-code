package com.raphael.app.codespaces;
import android.os.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
public class CsGhApi {
    public static final int ST_UNKNOWN = 0, ST_OFF = 1, ST_VM_UP = 2, ST_READY = 3, ST_CLOSING = 4;
    public static class RemoteCs { public String name="", displayName="", state="", repo="", machineDesc="", webUrl="", accountId="", accountLogin=""; }
    public static class MachineStatus { public int st = ST_UNKNOWN; public String vmState="", detail="", cwd="", liveUrl="", cfUrl="", usedToken=""; public int undo = 0; public boolean noServer = false, badToken = false; }
    public static class TunnelInfo { public String url=""; public long ts=0; }
    public static class RepoInfo { public long id=0; public String name="", fullName="", owner="", defaultBranch="main", description="", language="", htmlUrl="", updatedAt=""; public boolean isPrivate=false, isEmpty=false; }
    public static class MachineType { public String name="", displayName=""; public int cpus=0, memGb=0, diskGb=0; }
    public static class DevStatus { public boolean emptyRepo=false, exists=false, hasRaphael=false; public String devPath=".devcontainer/devcontainer.json"; public List<String> branches = new ArrayList<>(); }
    public interface PatCb { void done(boolean ok, String login, String scopes, String msg); }
    public interface ListCb { void done(boolean ok, List<RemoteCs> list, String msg); }
    public interface StateCb { void done(boolean ok, String state, String msg); }
    public interface StatusCb { void done(MachineStatus s); }
    public interface HealthCb { void done(boolean ok, String cwd, int undo, String cfUrl, String msg); }
    public interface GistCb { void done(boolean ok, String gistId, String msg); }
    public interface MapCb { void done(boolean ok, Map<String, TunnelInfo> map, String msg); }
    public interface RepoListCb { void done(boolean ok, List<RepoInfo> list, boolean hasMore, String msg); }
    public interface RepoCb { void done(boolean ok, RepoInfo repo, String msg); }
    public interface MachineTypesCb { void done(boolean ok, List<MachineType> list, String msg); }
    public interface DevCb { void done(boolean ok, DevStatus st, String msg); }
    public interface CreateCsCb { void done(boolean ok, RemoteCs cs, String msg); }
    public interface BoolCb { void done(boolean ok, String msg); }
    private static class GhRes { int code; String body="", scopes=""; JSONObject obj; }
    private static GhRes ghReqRaw(String pat, String m, String p, JSONObject b, int ms) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com" + p).openConnection();
        c.setInstanceFollowRedirects(false); c.setConnectTimeout(10000); c.setReadTimeout(ms);
        c.setRequestMethod(m); c.setRequestProperty("Authorization", "Bearer " + pat.trim());
        c.setRequestProperty("Accept", "application/vnd.github+json"); c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        c.setRequestProperty("User-Agent", "Raphael-Android");
        if (b != null) { c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); try (OutputStream o = c.getOutputStream()) { o.write(b.toString().getBytes("UTF-8")); } }
        else if ("POST".equals(m) || "PUT".equals(m)) { c.setDoOutput(true); c.setFixedLengthStreamingMode(0); }
        GhRes res = new GhRes(); res.code = c.getResponseCode();
        String sc = c.getHeaderField("X-OAuth-Scopes"); res.scopes = sc == null ? "" : sc;
        InputStream in = res.code < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) { byte[] bf = new byte[8192]; int n; while ((n = in.read(bf)) > 0) bo.write(bf, 0, n); in.close(); }
        c.disconnect(); res.body = bo.toString("UTF-8").trim();
        res.obj = res.body.startsWith("{") ? new JSONObject(res.body) : new JSONObject(); return res;
    }
    private static String ghErr(int c, JSONObject r, Exception e) {
        if (e != null) return "Ag: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        if (c == 401) return "PAT gecersiz (401)";
        if (c == 403) return "PAT yetkisi yetersiz (403)";
        if (c == 404) return "Bulunamadi (404)";
        String m = r != null ? r.optString("message", "") : "";
        return m.isEmpty() ? "HTTP " + c : m + " (" + c + ")";
    }
    private static String encSeg(String s) { try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; } }
    private static String encPath(String p) { String[] ps = p.split("/"); StringBuilder sb = new StringBuilder(); for (int i = 0; i < ps.length; i++) { if (i > 0) sb.append("/"); sb.append(encSeg(ps[i])); } return sb.toString(); }
    public static void testPat(final String pat, final PatCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        if (pat == null || pat.trim().isEmpty()) { cb.done(false, "", "", "PAT bos"); return; }
        new Thread(() -> {
            try {
                GhRes r = ghReqRaw(pat, "GET", "/user", null, 12000); boolean ok = r.code == 200;
                String lg = r.obj.optString("login", ""), sc = r.scopes.isEmpty() ? (pat.trim().startsWith("github_pat_") ? "fine-grained" : "") : r.scopes;
                h.post(() -> cb.done(ok, lg, sc, ok ? "Bagli: @" + lg : ghErr(r.code, r.obj, null)));
            } catch (Exception e) { h.post(() -> cb.done(false, "", "", ghErr(0, null, e))); }
        }).start();
    }
    public static void listCodespaces(final String pat, final String accId, final String accLogin, final ListCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        if (pat == null || pat.trim().isEmpty()) { cb.done(false, Collections.emptyList(), "PAT bos"); return; }
        new Thread(() -> {
            try {
                GhRes r = ghReqRaw(pat, "GET", "/user/codespaces?per_page=50", null, 12000);
                if (r.code != 200) { h.post(() -> cb.done(false, Collections.emptyList(), ghErr(r.code, r.obj, null))); return; }
                JSONArray arr = r.obj.optJSONArray("codespaces"); List<RemoteCs> out = new ArrayList<>();
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    RemoteCs cs = parseCs(arr.getJSONObject(i), accId, accLogin);
                    if (!cs.name.isEmpty()) out.add(cs);
                }
                h.post(() -> cb.done(true, out, "OK"));
            } catch (Exception e) { h.post(() -> cb.done(false, Collections.emptyList(), ghErr(0, null, e))); }
        }).start();
    }
    private static RemoteCs parseCs(JSONObject o, String accId, String accLogin) {
        RemoteCs cs = new RemoteCs();
        cs.name = o.optString("name", ""); cs.displayName = o.optString("display_name", ""); cs.state = o.optString("state", "");
        JSONObject rp = o.optJSONObject("repository"); cs.repo = rp != null ? rp.optString("full_name", "") : "";
        JSONObject mc = o.optJSONObject("machine"); cs.machineDesc = mc != null ? mc.optString("display_name", "") : "";
        cs.webUrl = o.optString("web_url", ""); cs.accountId = accId == null ? "" : accId; cs.accountLogin = accLogin == null ? "" : accLogin;
        return cs;
    }
    private static RepoInfo parseRepo(JSONObject o) {
        RepoInfo rp = new RepoInfo();
        rp.id = o.optLong("id", 0); rp.name = o.optString("name", ""); rp.fullName = o.optString("full_name", "");
        JSONObject ow = o.optJSONObject("owner"); rp.owner = ow != null ? ow.optString("login", "") : "";
        rp.defaultBranch = o.optString("default_branch", "main"); if (rp.defaultBranch.isEmpty()) rp.defaultBranch = "main";
        rp.description = o.isNull("description") ? "" : o.optString("description", "");
        rp.language = o.isNull("language") ? "" : o.optString("language", "");
        rp.isPrivate = o.optBoolean("private", false); rp.isEmpty = o.optLong("size", 0) == 0;
        rp.htmlUrl = o.optString("html_url", ""); rp.updatedAt = o.optString("updated_at", "");
        return rp;
    }
    public static void listRepos(final String pat, final int page, final RepoListCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        if (pat == null || pat.trim().isEmpty()) { cb.done(false, Collections.emptyList(), false, "PAT bos"); return; }
        new Thread(() -> {
            try {
                GhRes r = ghReqRaw(pat, "GET", "/user/repos?per_page=100&page=" + Math.max(1, page) + "&sort=updated&affiliation=owner,collaborator", null, 15000);
                if (r.code != 200 || !r.body.startsWith("[")) { h.post(() -> cb.done(false, Collections.emptyList(), false, ghErr(r.code, r.obj, null))); return; }
                JSONArray arr = new JSONArray(r.body); List<RepoInfo> out = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) { RepoInfo rp = parseRepo(arr.getJSONObject(i)); if (!rp.fullName.isEmpty()) out.add(rp); }
                final boolean more = arr.length() >= 100;
                h.post(() -> cb.done(true, out, more, "OK"));
            } catch (Exception e) { h.post(() -> cb.done(false, Collections.emptyList(), false, ghErr(0, null, e))); }
        }).start();
    }
    public static void createRepo(final String pat, final String name, final String desc, final boolean isPrivate, final boolean autoInit, final RepoCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                JSONObject b = new JSONObject().put("name", name.trim()).put("private", isPrivate).put("auto_init", autoInit);
                if (desc != null && !desc.trim().isEmpty()) b.put("description", desc.trim());
                GhRes r = ghReqRaw(pat, "POST", "/user/repos", b, 15000);
                if (r.code == 201 || r.code == 200) { RepoInfo rp = parseRepo(r.obj); h.post(() -> cb.done(true, rp, "Repo olusturuldu")); }
                else { String msg = ghErr(r.code, r.obj, null); h.post(() -> cb.done(false, null, msg)); }
            } catch (Exception e) { h.post(() -> cb.done(false, null, ghErr(0, null, e))); }
        }).start();
    }
    public static void deleteRepo(final String pat, final String owner, final String repo, final StateCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try { GhRes r = ghReqRaw(pat, "DELETE", "/repos/" + encSeg(owner) + "/" + encSeg(repo), null, 20000); boolean ok = r.code == 204 || r.code == 200 || r.code == 202; h.post(() -> cb.done(ok, ok ? "Deleted" : "", ok ? "Repo silindi" : ghErr(r.code, r.obj, null))); }
            catch (Exception e) { h.post(() -> cb.done(false, "", ghErr(0, null, e))); }
        }).start();
    }
    private static String b64DecodeStr(String s) {
        try { return new String(java.util.Base64.getDecoder().decode(s.replaceAll("\\s+", "")), "UTF-8"); } catch (Exception e) { return ""; }
    }
    private static String b64EncodeStr(String s) throws Exception {
        return java.util.Base64.getEncoder().encodeToString(s.getBytes("UTF-8"));
    }
    /** Uygulama context'i (asset okumak icin). CsManager olusturulurken atanir. */
    public static android.content.Context appCtx;
    public static final String[] SERVER_FILES = { "server.py", "csctl.sh", "boot.py", "gist_sync.py", "install.sh", "mcp_server.py", "mcpctl.sh" };
    public static final String DEV_MARK = ".raphael/install.sh";

    public static String readAsset(String name) {
        try {
            if (appCtx == null) return null;
            java.io.InputStream is = appCtx.getAssets().open("server/" + name);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close(); return bo.toString("UTF-8");
        } catch (Exception e) { return null; }
    }

    /** Sunucu dosyalari repoya .raphael/ altina yazilir -> baska hicbir yere (ham URL vb.) bagimli degil. */
    public static String raphaelDevcontainerJson() {
        try {
            JSONObject port7788 = new JSONObject().put("label", "Raphael CS").put("onAutoForward", "silent");
            JSONObject port7789 = new JSONObject().put("label", "Raphael MCP").put("onAutoForward", "silent");
            JSONObject root = new JSONObject().put("name", "raphael-cs")
                .put("forwardPorts", new JSONArray().put(7788).put(7789))
                .put("portsAttributes", new JSONObject().put("7788", port7788).put("7789", port7789))
                .put("postCreateCommand", "bash .raphael/install.sh >/tmp/rph-cs-install.log 2>&1 || true")
                .put("postStartCommand", "bash .raphael/install.sh >/tmp/rph-cs-start.log 2>&1 || true");
            return root.toString(2) + "\n";
        } catch (Exception e) { return "{}"; }
    }
    /** Acik bir codespace terminaline yapistirilacak elle kurulum komutu (repo icinde .raphael/ olmali). */
    public static String oneLineInstallCmd(String seed, String gistId, String pat, String csName) {
        StringBuilder boot = new StringBuilder("{\"seed\":\"").append(seed == null ? "" : seed).append("\"");
        if (gistId != null && !gistId.isEmpty() && pat != null && !pat.isEmpty()) boot.append(",\"gist_id\":\"").append(gistId).append("\",\"pat\":\"").append(pat).append("\"");
        boot.append("}");
        return "cd \"$(dirname \"$(ls -d /workspaces/*/.raphael | head -1)\")\" && RPH_CS_BOOT='" + boot + "' bash .raphael/install.sh";
    }
    public static void checkDevcontainer(final String pat, final String owner, final String repo, final String defBranch, final DevCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                DevStatus ds = new DevStatus();
                GhRes br = ghReqRaw(pat, "GET", "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/branches?per_page=15", null, 10000);
                if (br.code == 200 && br.body.startsWith("[")) {
                    JSONArray arr = new JSONArray(br.body);
                    for (int i = 0; i < arr.length(); i++) { String bn = arr.getJSONObject(i).optString("name", ""); if (!bn.isEmpty()) ds.branches.add(bn); }
                }
                if (ds.branches.isEmpty()) { ds.emptyRepo = true; ds.branches.add(defBranch == null || defBranch.isEmpty() ? "main" : defBranch); h.post(() -> cb.done(true, ds, "Bos repo")); return; }
                String ref = ds.branches.contains(defBranch) ? defBranch : ds.branches.get(0);
                GhRes dc = ghReqRaw(pat, "GET", "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/contents/.devcontainer/devcontainer.json?ref=" + encSeg(ref), null, 10000);
                if (dc.code == 200) {
                    ds.exists = true;
                    String txt = b64DecodeStr(dc.obj.optString("content", ""));
                    ds.hasRaphael = txt.contains(DEV_MARK);
                    boolean oldRaphael = !ds.hasRaphael && (txt.contains("raphael-cs") || txt.contains("7788"));
                    if (!ds.hasRaphael && !oldRaphael) {
                        GhRes dc2 = ghReqRaw(pat, "GET", "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/contents/.devcontainer/raphael/devcontainer.json?ref=" + encSeg(ref), null, 10000);
                        if (dc2.code == 200 && b64DecodeStr(dc2.obj.optString("content", "")).contains(DEV_MARK)) { ds.hasRaphael = true; ds.devPath = ".devcontainer/raphael/devcontainer.json"; }
                        else ds.devPath = ".devcontainer/raphael/devcontainer.json";
                    }
                }
                h.post(() -> cb.done(true, ds, "OK"));
            } catch (Exception e) { h.post(() -> cb.done(false, new DevStatus(), ghErr(0, null, e))); }
        }).start();
    }
    private static GhRes putFileSync(String pat, String owner, String repo, String path, String branch, String content, String msg) throws Exception {
        String ep = "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/contents/" + encPath(path);
        String sha = "";
        GhRes ex = ghReqRaw(pat, "GET", ep + (branch != null && !branch.isEmpty() ? "?ref=" + encSeg(branch) : ""), null, 10000);
        if (ex.code == 200) sha = ex.obj.optString("sha", "");
        JSONObject b = new JSONObject().put("message", msg).put("content", b64EncodeStr(content));
        if (branch != null && !branch.isEmpty()) b.put("branch", branch);
        if (!sha.isEmpty()) b.put("sha", sha);
        return ghReqRaw(pat, "PUT", ep, b, 15000);
    }
    private static GhRes putFileIfChanged(String pat, String owner, String repo, String path, String branch, String content, String msg) throws Exception {
        String ep = "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/contents/" + encPath(path);
        GhRes ex = ghReqRaw(pat, "GET", ep + (branch != null && !branch.isEmpty() ? "?ref=" + encSeg(branch) : ""), null, 10000);
        if (ex.code == 200) {
            String cur = b64DecodeStr(ex.obj.optString("content", ""));
            if (cur.equals(content)) return ex;
        }
        return putFileSync(pat, owner, repo, path, branch, content, msg);
    }
    public static void commitDevcontainer(final String pat, final String owner, final String repo, final String branch, final boolean emptyRepo, final String devPath, final BoolCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                String useBr = branch;
                if (emptyRepo) {
                    GhRes rm = putFileSync(pat, owner, repo, "README.md", "", "# " + repo + "\n", "Raphael: ilk README");
                    if (rm.code != 200 && rm.code != 201) { h.post(() -> cb.done(false, "Ilk commit basarisiz: " + ghErr(rm.code, rm.obj, null))); return; }
                    useBr = "";
                }
                String p = (devPath == null || devPath.isEmpty()) ? ".devcontainer/devcontainer.json" : devPath;
                for (String fn : SERVER_FILES) {
                    String content = readAsset(fn);
                    if (content == null) { h.post(() -> cb.done(false, "Uygulama icinde sunucu dosyasi yok: " + fn)); return; }
                    GhRes fr = putFileIfChanged(pat, owner, repo, ".raphael/" + fn, useBr, content, "Raphael: sunucu dosyasi " + fn);
                    if (fr.code != 200 && fr.code != 201) { final GhRes ff = fr; h.post(() -> cb.done(false, ".raphael/" + fn + " yazilamadi: " + ghErr(ff.code, ff.obj, null))); return; }
                }
                GhRes r = putFileIfChanged(pat, owner, repo, p, useBr, raphaelDevcontainerJson(), "Raphael Codespaces MCP sunucu kurulumu");
                boolean ok = r.code == 200 || r.code == 201;
                h.post(() -> cb.done(ok, ok ? "Eklendi: " + p + " + .raphael/" : ghErr(r.code, r.obj, null)));
            } catch (Exception e) { h.post(() -> cb.done(false, ghErr(0, null, e))); }
        }).start();
    }
    public static void listRepoMachines(final String pat, final String owner, final String repo, final String ref, final MachineTypesCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                String q = (ref != null && !ref.isEmpty()) ? "?ref=" + encSeg(ref) : "";
                GhRes r = ghReqRaw(pat, "GET", "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/codespaces/machines" + q, null, 12000);
                if (r.code != 200 && !q.isEmpty()) r = ghReqRaw(pat, "GET", "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/codespaces/machines", null, 12000);
                if (r.code != 200) { GhRes fr = r; h.post(() -> cb.done(false, Collections.emptyList(), ghErr(fr.code, fr.obj, null))); return; }
                JSONArray arr = r.obj.optJSONArray("machines"); List<MachineType> out = new ArrayList<>();
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i); MachineType mt = new MachineType();
                    mt.name = o.optString("name", ""); mt.displayName = o.optString("display_name", mt.name);
                    mt.cpus = o.optInt("cpus", 0);
                    mt.memGb = (int) Math.round(o.optLong("memory_in_bytes", 0) / 1073741824.0);
                    mt.diskGb = (int) Math.round(o.optLong("storage_in_bytes", 0) / 1073741824.0);
                    if (!mt.name.isEmpty()) out.add(mt);
                }
                h.post(() -> cb.done(true, out, "OK"));
            } catch (Exception e) { h.post(() -> cb.done(false, Collections.emptyList(), ghErr(0, null, e))); }
        }).start();
    }
    public static void ensureBootSecret(final String pat, final String seed, final String gistId, final long repoId, final BoolCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                GhRes pk = ghReqRaw(pat, "GET", "/user/codespaces/secrets/public-key", null, 10000);
                if (pk.code != 200) { h.post(() -> cb.done(false, "Secret public key alinamadi: " + ghErr(pk.code, pk.obj, null))); return; }
                String keyId = pk.obj.optString("key_id", ""), keyB64 = pk.obj.optString("key", "");
                if (keyId.isEmpty() || keyB64.isEmpty()) { h.post(() -> cb.done(false, "Gecersiz public key")); return; }
                JSONObject payload = new JSONObject().put("seed", seed).put("gist_id", gistId == null ? "" : gistId).put("pat", pat);
                String enc = CsCrypto.sealBoxBase64(payload.toString().getBytes("UTF-8"), keyB64);
                JSONObject body = new JSONObject().put("encrypted_value", enc).put("key_id", keyId).put("visibility", "all");
                GhRes put = ghReqRaw(pat, "PUT", "/user/codespaces/secrets/RPH_CS_BOOT", body, 12000);
                if (put.code != 201 && put.code != 204 && put.code != 200 && repoId > 0) {
                    body.put("visibility", "selected").put("selected_repository_ids", new JSONArray().put(repoId));
                    put = ghReqRaw(pat, "PUT", "/user/codespaces/secrets/RPH_CS_BOOT", body, 12000);
                }
                if (put.code == 201 || put.code == 204 || put.code == 200) {
                    if (repoId > 0) {
                        try { ghReqRaw(pat, "PUT", "/user/codespaces/secrets/RPH_CS_BOOT/repositories/" + repoId, null, 8000); } catch (Exception ignored) {}
                    }
                    h.post(() -> cb.done(true, "RPH_CS_BOOT hazir"));
                } else {
                    GhRes fp = put; h.post(() -> cb.done(false, "Boot secret yazilamadi: " + ghErr(fp.code, fp.obj, null)));
                }
            } catch (Exception e) { h.post(() -> cb.done(false, ghErr(0, null, e))); }
        }).start();
    }
    public static void createCodespace(final String pat, final String owner, final String repo, final String ref, final String machine, final String devPath, final String displayName, final CreateCsCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                JSONObject b = new JSONObject().put("idle_timeout_minutes", 30);
                if (ref != null && !ref.isEmpty()) b.put("ref", ref);
                if (machine != null && !machine.isEmpty()) b.put("machine", machine);
                if (devPath != null && !devPath.isEmpty()) b.put("devcontainer_path", devPath);
                if (displayName != null && !displayName.isEmpty()) b.put("display_name", displayName);
                GhRes r = ghReqRaw(pat, "POST", "/repos/" + encSeg(owner) + "/" + encSeg(repo) + "/codespaces", b, 25000);
                if (r.code == 201 || r.code == 200 || r.code == 202) {
                    RemoteCs cs = parseCs(r.obj, "", "");
                    h.post(() -> cb.done(true, cs, "Codespace olusturuldu"));
                } else { h.post(() -> cb.done(false, null, ghErr(r.code, r.obj, null))); }
            } catch (Exception e) { h.post(() -> cb.done(false, null, ghErr(0, null, e))); }
        }).start();
    }
    public static void setupDotfilesRepo(final String pat, final String login, final BoolCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                if (login == null || login.isEmpty()) { h.post(() -> cb.done(false, "Once hesabi Test ile dogrulayin")); return; }
                GhRes chk = ghReqRaw(pat, "GET", "/repos/" + encSeg(login) + "/dotfiles", null, 10000);
                if (chk.code == 404) {
                    GhRes cr = ghReqRaw(pat, "POST", "/user/repos", new JSONObject().put("name", "dotfiles").put("private", true).put("auto_init", true).put("description", "Raphael Codespaces auto-bootstrap"), 15000);
                    if (cr.code != 201 && cr.code != 200) { h.post(() -> cb.done(false, "dotfiles olusturulamadi: " + ghErr(cr.code, cr.obj, null))); return; }
                }
                GhRes r = null;
                for (String fn : SERVER_FILES) {
                    String content = readAsset(fn);
                    if (content == null) { h.post(() -> cb.done(false, "Sunucu dosyasi asset'te yok: " + fn)); return; }
                    r = putFileIfChanged(pat, login, "dotfiles", fn, "", content, "Raphael dotfiles: " + fn);
                    if (r.code != 200 && r.code != 201) break;
                }
                final GhRes fr = r;
                boolean ok = fr.code == 200 || fr.code == 201;
                h.post(() -> cb.done(ok, ok ? login + "/dotfiles hazir! github.com/settings/codespaces icinden Automatically install dotfiles acin. (Not: yeniden baslatmada sunucuyu devcontainer modu otomatik acar.)" : ghErr(fr.code, fr.obj, null)));
            } catch (Exception e) { h.post(() -> cb.done(false, ghErr(0, null, e))); }
        }).start();
    }
    public static void getCodespace(final String pat, final String csName, final StateCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try { GhRes r = ghReqRaw(pat, "GET", "/user/codespaces/" + encSeg(csName), null, 10000); boolean ok = r.code == 200; h.post(() -> cb.done(ok, r.obj.optString("state", ""), ok ? "OK" : ghErr(r.code, r.obj, null))); }
            catch (Exception e) { h.post(() -> cb.done(false, "", ghErr(0, null, e))); }
        }).start();
    }
    public static void startCodespace(final String pat, final String csName, final StateCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try { GhRes r = ghReqRaw(pat, "POST", "/user/codespaces/" + encSeg(csName) + "/start", null, 20000); boolean ok = r.code == 200 || r.code == 202; h.post(() -> cb.done(ok, r.obj.optString("state", "Starting"), ok ? "Baslatildi" : ghErr(r.code, r.obj, null))); }
            catch (Exception e) { h.post(() -> cb.done(false, "", ghErr(0, null, e))); }
        }).start();
    }
    public static void stopCodespace(final String pat, final String csName, final StateCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try { GhRes r = ghReqRaw(pat, "POST", "/user/codespaces/" + encSeg(csName) + "/stop", null, 20000); boolean ok = r.code == 200 || r.code == 202; h.post(() -> cb.done(ok, r.obj.optString("state", "ShuttingDown"), ok ? "Durduruldu" : ghErr(r.code, r.obj, null))); }
            catch (Exception e) { h.post(() -> cb.done(false, "", ghErr(0, null, e))); }
        }).start();
    }
    public static void deleteCodespace(final String pat, final String csName, final StateCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try { GhRes r = ghReqRaw(pat, "DELETE", "/user/codespaces/" + encSeg(csName), null, 20000); boolean ok = r.code == 200 || r.code == 202 || r.code == 204; h.post(() -> cb.done(ok, "Deleted", ok ? "Codespace silindi" : ghErr(r.code, r.obj, null))); }
            catch (Exception e) { h.post(() -> cb.done(false, "", ghErr(0, null, e))); }
        }).start();
    }
    private static String ensureGistSync(String pat, String cachedId, String[] errOut) throws Exception {
        if (cachedId != null && !cachedId.isEmpty()) {
            GhRes r = ghReqRaw(pat, "GET", "/gists/" + cachedId, null, 10000);
            if (r.code == 200 && r.obj.optJSONObject("files") != null) return cachedId;
        }
        GhRes ls = ghReqRaw(pat, "GET", "/gists?per_page=30", null, 12000);
        if (ls.code == 200 && ls.body.startsWith("[")) {
            JSONArray arr = new JSONArray(ls.body);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if ("raphael-cs-tunnels".equals(o.optString("description"))) return o.optString("id", "");
            }
        }
        JSONObject body = new JSONObject().put("description", "raphael-cs-tunnels").put("public", false)
            .put("files", new JSONObject().put("tunnels.json", new JSONObject().put("content", "{}")));
        GhRes cr = ghReqRaw(pat, "POST", "/gists", body, 12000);
        if (cr.code == 201 || cr.code == 200) return cr.obj.optString("id", "");
        errOut[0] = cr.code == 403 || cr.code == 404 ? "PAT gist izni eksik (Tokens > gist secin)" : ghErr(cr.code, cr.obj, null);
        return "";
    }
    public static void ensureTunnelGist(final String pat, final String cachedId, final GistCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try { String[] err = {""}; String gid = ensureGistSync(pat, cachedId, err); h.post(() -> cb.done(!gid.isEmpty(), gid, gid.isEmpty() ? err[0] : "OK")); }
            catch (Exception e) { h.post(() -> cb.done(false, "", ghErr(0, null, e))); }
        }).start();
    }
    private static Map<String, TunnelInfo> readGistMapSync(String pat, String gid) {
        Map<String, TunnelInfo> out = new HashMap<>();
        try {
            GhRes r = ghReqRaw(pat, "GET", "/gists/" + gid, null, 10000); if (r.code != 200) return out;
            JSONObject fs = r.obj.optJSONObject("files"); if (fs == null) return out;
            JSONObject tf = fs.optJSONObject("tunnels.json"); if (tf == null) return out;
            JSONObject mp = new JSONObject(tf.optString("content", "{}"));
            Iterator<String> ks = mp.keys(); while (ks.hasNext()) { String k = ks.next(); JSONObject v = mp.optJSONObject(k); if (v != null) { TunnelInfo ti = new TunnelInfo(); ti.url = CsConfig.normUrl(v.optString("url", "")); ti.ts = v.optLong("ts", 0); if (!ti.url.isEmpty()) out.put(k, ti); } }
        } catch (Exception ignored) {} return out;
    }
    public static void readTunnelMap(final String pat, final String gistId, final MapCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        if (pat == null || pat.isEmpty() || gistId == null || gistId.isEmpty()) { cb.done(false, Collections.emptyMap(), "Bos"); return; }
        new Thread(() -> { Map<String, TunnelInfo> m = readGistMapSync(pat, gistId); h.post(() -> cb.done(true, m, "OK")); }).start();
    }
    public static void pushGistToServer(final String baseUrl, final String token, final String gistId, final String pat) {
        if (baseUrl.isEmpty() || token.isEmpty() || gistId.isEmpty() || pat.isEmpty()) return;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(CsConfig.normUrl(baseUrl) + "/cs/set_gist").openConnection();
                c.setInstanceFollowRedirects(false); c.setConnectTimeout(6000); c.setReadTimeout(8000);
                c.setRequestMethod("POST"); c.setRequestProperty("Authorization", "Bearer " + token.trim()); c.setRequestProperty("X-Raphael-Auth", "Bearer " + token.trim()); c.setRequestProperty("X-Tunnel-Skip-AntiPhishing-Page", "true");
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); c.setDoOutput(true);
                try (OutputStream o = c.getOutputStream()) { o.write(new JSONObject().put("gist_id", gistId).put("pat", pat).toString().getBytes("UTF-8")); }
                c.getResponseCode(); c.disconnect();
            } catch (Exception ignored) {}
        }).start();
    }
    private static MachineStatus healthSync(String u, String tk) {
        MachineStatus ms = new MachineStatus();
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(CsConfig.normUrl(u) + "/health").openConnection();
            c.setInstanceFollowRedirects(true); c.setConnectTimeout(6000); c.setReadTimeout(9000);
            c.setRequestMethod("GET"); c.setRequestProperty("Authorization", "Bearer " + tk.trim()); c.setRequestProperty("X-Raphael-Auth", "Bearer " + tk.trim()); c.setRequestProperty("X-Tunnel-Skip-AntiPhishing-Page", "true"); c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            String finalHost = c.getURL() != null && c.getURL().getHost() != null ? c.getURL().getHost().toLowerCase(Locale.US) : "";
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if (in != null) { byte[] bf = new byte[4096]; int n; while ((n = in.read(bf)) > 0) bo.write(bf, 0, n); in.close(); }
            c.disconnect(); String s = bo.toString("UTF-8").trim();
            if (code == 200 && s.startsWith("{")) { JSONObject o = new JSONObject(s); if (o.optBoolean("ok")) { ms.st = ST_READY; ms.cwd = o.optString("cwd", ""); ms.undo = o.optInt("undo", 0); ms.cfUrl = CsConfig.normUrl(o.optString("cf_url", "")); ms.liveUrl = CsConfig.normUrl(u); ms.usedToken = tk.trim(); ms.detail = ms.cwd.isEmpty() ? "Bagli" : ms.cwd; return ms; } }
            ms.st = ST_OFF;
            if (code == 401 || code == 403) { ms.badToken = true; ms.detail = "Token hatali"; }
            else if ("github.com".equals(finalHost) || finalHost.endsWith(".github.com")) { ms.noServer = true; ms.detail = "Port private"; }
            else { ms.noServer = true; ms.detail = (code == 301 || code == 302) ? "Port private" : code == 404 ? "Sunucu/tunel kapali" : "HTTP " + code; }
        } catch (Exception e) { ms.st = ST_OFF; ms.noServer = true; ms.detail = e.getMessage() == null ? "Erisilemiyor" : e.getMessage(); }
        return ms;
    }
    public static void healthCheck(final String u, final String tk, final HealthCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> { MachineStatus r = healthSync(u, tk); h.post(() -> cb.done(r.st == ST_READY, r.cwd, r.undo, r.cfUrl, r.detail)); }).start();
    }
    public static void probeMachine(final CsProfiles.Machine m, final String vmKnown, final String gistUrl, final String pat, final StatusCb cb) {
        probeMachine(m, vmKnown, gistUrl, pat, "", cb);
    }
    public static void probeMachine(final CsProfiles.Machine m, final String vmKnown, final String gistUrl, final String pat, final String derivedToken, final StatusCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String vm = vmKnown == null ? "" : vmKnown;
            if (vm.isEmpty() && pat != null && !pat.isEmpty() && !m.csName.isEmpty()) {
                try { GhRes r = ghReqRaw(pat, "GET", "/user/codespaces/" + encSeg(m.csName), null, 8000); if (r.code == 200) vm = r.obj.optString("state", ""); } catch (Exception ignored) {}
            }
            String tryTok = !m.token.isEmpty() ? m.token : (derivedToken == null ? "" : derivedToken.trim());
            MachineStatus ms;
            if (vm.equalsIgnoreCase("Shutdown") || vm.equalsIgnoreCase("Stopped")) { ms = new MachineStatus(); ms.st = ST_OFF; ms.vmState = vm; ms.noServer = m.token.isEmpty(); ms.detail = "Kapali (" + vm + ")"; }
            else if (vm.equalsIgnoreCase("ShuttingDown") || vm.equalsIgnoreCase("Stopping")) { ms = new MachineStatus(); ms.st = ST_CLOSING; ms.vmState = vm; ms.detail = "Kapaniyor (" + vm + ")..."; }
            else if (vm.equalsIgnoreCase("Starting") || vm.equalsIgnoreCase("Rebuilding") || vm.equalsIgnoreCase("Queued") || vm.equalsIgnoreCase("Creating")) { ms = new MachineStatus(); ms.st = ST_VM_UP; ms.vmState = vm; ms.detail = vm; }
            else if (!tryTok.isEmpty() && (!(gistUrl == null || gistUrl.isEmpty()) || !m.tunnelUrl.isEmpty() || !m.url.isEmpty())) {
                List<String> cands = new ArrayList<>();
                // Kalici adres her zaman once: app.github.dev dogru cs adini tasir
                if (!m.url.isEmpty()) cands.add(m.url);
                if (!m.tunnelUrl.isEmpty() && !cands.contains(m.tunnelUrl)) cands.add(m.tunnelUrl);
                if (gistUrl != null && !gistUrl.isEmpty()) {
                    String gu = CsConfig.normUrl(gistUrl);
                    if (!cands.contains(gu)) cands.add(gu);
                }
                ms = null; for (String cu : cands) { MachineStatus t = healthSync(cu, tryTok); if (t.st == ST_READY) { ms = t; break; } if (ms == null) ms = t; }
                if (ms == null) ms = new MachineStatus();
                ms.vmState = vm;
                if (ms.st != ST_READY && "Available".equalsIgnoreCase(vm)) { ms.st = ST_VM_UP; ms.detail = "VM acik · " + ms.detail; }
            } else { ms = new MachineStatus(); ms.vmState = vm; ms.noServer = true; ms.st = "Available".equalsIgnoreCase(vm) ? ST_VM_UP : ST_UNKNOWN; ms.detail = ms.st == ST_VM_UP ? "VM acik · Sunucu yok" : "Sunucu/Token yok"; }
            final MachineStatus fms = ms; h.post(() -> cb.done(fms));
        }).start();
    }
}
