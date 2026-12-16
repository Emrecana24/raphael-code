package com.raphael.app.codespaces;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Bagimsiz Codespaces MCP sunucusu (port 7789) icin kurulum, baslatma, durdurma ve canli protokol testi.
 */
public class CsMcpClient {
    public static final int MCP_PORT = 7789;

    public static class McpState {
        public boolean running = false;
        public boolean cfOk = false;
        public String primaryLink = "";
        public String cfLink = "";
        public String devLink = "";
        public String bareUrl = "";
        public String token = "";
        public int toolCount = 0;
        public String detail = "";
    }

    public static class CancelFlag {
        public volatile boolean cancelled = false;
    }

    public interface ProbeCb { void onDone(McpState st); }
    public interface StepCb { void onStep(String msg); void onDone(boolean ok, McpState st, String msg); }

    private static class HttpRes {
        int code = -1;
        String body = "";
        String err = "";
    }

    private static HttpRes httpCall(String method, String fullUrl, String bearerTok, String body, boolean skipAntiPhishing, int readMs) {
        HttpRes r = new HttpRes();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(fullUrl).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(readMs);
            c.setRequestMethod(method);
            if (bearerTok != null && !bearerTok.isEmpty()) {
                c.setRequestProperty("Authorization", "Bearer " + bearerTok.trim());
                c.setRequestProperty("X-Raphael-Auth", "Bearer " + bearerTok.trim());
            }
            if (skipAntiPhishing) c.setRequestProperty("X-Tunnel-Skip-AntiPhishing-Page", "true");
            c.setRequestProperty("Accept", "application/json, text/event-stream");
            if (body != null) {
                byte[] data = body.getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(data.length);
                try (OutputStream os = c.getOutputStream()) { os.write(data); }
            }
            r.code = c.getResponseCode();
            InputStream in = r.code < 400 ? c.getInputStream() : c.getErrorStream();
            if (in != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < 512000) bo.write(buf, 0, n);
                in.close();
                r.body = bo.toString("UTF-8").trim();
            }
        } catch (Exception e) {
            r.err = (e.getMessage() == null || e.getMessage().isEmpty()) ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            if (c != null) c.disconnect();
        }
        return r;
    }

    private static String resolve7788Base(CsProfiles.Machine m, String tok7788) {
        if (tok7788 == null || tok7788.isEmpty()) return "";
        List<String> cands = new ArrayList<>();
        if (!m.live.isEmpty()) cands.add(m.live);
        if (!m.url.isEmpty() && !cands.contains(m.url)) cands.add(m.url);
        if (!m.csName.isEmpty()) {
            String du = CsProfiles.defUrl(m.csName);
            if (!cands.contains(du)) cands.add(du);
        }
        if (!m.tunnelUrl.isEmpty() && !cands.contains(m.tunnelUrl)) cands.add(m.tunnelUrl);
        for (String u : cands) {
            HttpRes r = httpCall("GET", CsConfig.normUrl(u) + "/health", tok7788, null, true, 7000);
            if (r.code == 200 && r.body.startsWith("{")) {
                try {
                    if (new JSONObject(r.body).optBoolean("ok")) return CsConfig.normUrl(u);
                } catch (Exception ignored) {}
            }
        }
        return "";
    }

    private static class ExecRes {
        boolean ok = false;
        int code = -1;
        String out = "";
        String err = "";
    }

    private static ExecRes exec7788(String url7788, String tok7788, String cmd, int timeoutSec, CancelFlag cf) {
        ExecRes er = new ExecRes();
        try {
            JSONObject body = new JSONObject().put("cmd", cmd).put("timeout", timeoutSec);
            HttpRes st = httpCall("POST", url7788 + "/exec", tok7788, body.toString(), true, 12000);
            if (st.code != 200 || !st.body.startsWith("{")) {
                er.err = st.err.isEmpty() ? "HTTP " + st.code : st.err;
                return er;
            }
            JSONObject so = new JSONObject(st.body);
            if (!so.optBoolean("ok")) {
                er.err = so.optString("err", "exec baslatilamadi");
                return er;
            }
            String jid = so.optString("job_id", "");
            long t0 = System.currentTimeMillis();
            while (true) {
                if (cf != null && cf.cancelled) {
                    httpCall("POST", url7788 + "/kill/" + jid, tok7788, "{}", true, 5000);
                    er.err = "Iptal edildi";
                    return er;
                }
                Thread.sleep(600);
                if ((System.currentTimeMillis() - t0) / 1000 > timeoutSec + 10) {
                    er.err = "Komut zaman asimi";
                    return er;
                }
                HttpRes jr = httpCall("GET", url7788 + "/job/" + jid, tok7788, null, true, 10000);
                if (jr.code == 200 && jr.body.startsWith("{")) {
                    JSONObject jo = new JSONObject(jr.body);
                    if (jo.optBoolean("done")) {
                        er.code = jo.optInt("exit_code", -1);
                        er.out = jo.optString("output", "");
                        er.ok = er.code == 0 && !jo.optBoolean("timed_out");
                        return er;
                    }
                }
            }
        } catch (Exception e) {
            er.err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return er;
        }
    }

    private static class McpTestRes {
        boolean ok = false;
        int tools = 0;
        int httpCode = -1;
        String err = "";
    }

    private static McpTestRes testMcpEndpoint(String baseUrl, String mcpToken, boolean skipAntiPhishing) {
        McpTestRes res = new McpTestRes();
        if (baseUrl == null || baseUrl.isEmpty() || mcpToken == null || mcpToken.isEmpty()) {
            res.err = "Adres veya token bos";
            return res;
        }
        String ep = CsConfig.normUrl(baseUrl) + "/mcp/t/" + mcpToken.trim();
        try {
            JSONObject initReq = new JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "initialize")
                .put("params", new JSONObject()
                    .put("protocolVersion", "2025-03-26")
                    .put("capabilities", new JSONObject())
                    .put("clientInfo", new JSONObject().put("name", "Raphael-Android").put("version", "10.0")));
            HttpRes r1 = httpCall("POST", ep, null, initReq.toString(), skipAntiPhishing, 10000);
            res.httpCode = r1.code;
            if (r1.code != 200 || !r1.body.startsWith("{")) {
                res.err = r1.err.isEmpty() ? ("HTTP " + r1.code) : r1.err;
                return res;
            }
            JSONObject j1 = new JSONObject(r1.body);
            JSONObject initResult = j1.optJSONObject("result");
            if (initResult == null || (!initResult.has("protocolVersion") && !initResult.has("serverInfo"))) {
                res.err = "Gecersiz MCP initialize yaniti";
                return res;
            }

            JSONObject listReq = new JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 2)
                .put("method", "tools/list")
                .put("params", new JSONObject());
            HttpRes r2 = httpCall("POST", ep, null, listReq.toString(), skipAntiPhishing, 10000);
            res.httpCode = r2.code;
            if (r2.code != 200 || !r2.body.startsWith("{")) {
                res.err = r2.err.isEmpty() ? ("tools/list HTTP " + r2.code) : r2.err;
                return res;
            }
            JSONObject j2 = new JSONObject(r2.body);
            JSONObject lr = j2.optJSONObject("result");
            JSONArray tools = lr != null ? lr.optJSONArray("tools") : null;
            if (tools == null || tools.length() == 0) {
                res.err = "MCP arac listesi bos";
                return res;
            }
            res.ok = true;
            res.tools = tools.length();
            return res;
        } catch (Exception e) {
            res.err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return res;
        }
    }

    private static McpState testAndBuildState(String cfBase, String devBase, String mcpToken) {
        McpState st = new McpState();
        st.token = mcpToken == null ? "" : mcpToken.trim();
        String cf = CsConfig.normUrl(cfBase);
        String dv = CsConfig.normUrl(devBase);
        if (!dv.isEmpty() && !st.token.isEmpty()) st.devLink = dv + "/mcp/t/" + st.token;

        if (!cf.isEmpty() && !st.token.isEmpty()) {
            McpTestRes tr = testMcpEndpoint(cf, st.token, false);
            if (tr.ok) {
                st.running = true;
                st.cfOk = true;
                st.cfLink = cf + "/mcp/t/" + st.token;
                st.primaryLink = st.cfLink;
                st.bareUrl = cf + "/mcp";
                st.toolCount = tr.tools;
                st.detail = "Aktif · " + tr.tools + " arac (Cloudflare HTTPS)";
                return st;
            }
        }
        if (!dv.isEmpty() && !st.token.isEmpty()) {
            McpTestRes tr = testMcpEndpoint(dv, st.token, false);
            if (tr.ok) {
                st.running = true;
                st.cfOk = false;
                st.devLink = dv + "/mcp/t/" + st.token;
                st.primaryLink = st.devLink;
                st.bareUrl = dv + "/mcp";
                st.toolCount = tr.tools;
                st.detail = "Aktif · " + tr.tools + " arac (DevTunnel HTTPS)";
                return st;
            }
            McpTestRes tr2 = testMcpEndpoint(dv, st.token, true);
            if (tr2.ok) {
                st.running = true;
                st.cfOk = false;
                st.devLink = dv + "/mcp/t/" + st.token;
                st.primaryLink = st.devLink;
                st.bareUrl = dv + "/mcp";
                st.toolCount = tr2.tools;
                st.detail = "Aktif (DevTunnel · Cloudflare bekleniyor/yok)";
                return st;
            }
        }
        st.running = false;
        st.detail = "Kapali";
        return st;
    }

    private static String parseLineVal(String out, String prefix) {
        if (out == null) return "";
        for (String ln : out.replace("\r", "").split("\n")) {
            String t = ln.trim();
            if (t.startsWith(prefix)) return t.substring(prefix.length()).trim();
        }
        return "";
    }

    private static String tok7788For(CsProfiles.Machine m, CsProfiles.Account acc) {
        if (m != null && !m.token.isEmpty()) return m.token;
        if (acc != null && !acc.bootSeed.isEmpty() && m != null && !m.csName.isEmpty()) return acc.deriveToken(m.csName);
        return "";
    }

    private static String mcpTokFor(CsProfiles.Machine m, CsProfiles.Account acc) {
        if (m != null && !m.mcpToken.isEmpty()) return m.mcpToken;
        if (acc != null && !acc.bootSeed.isEmpty() && m != null && !m.csName.isEmpty()) return acc.deriveMcpToken(m.csName);
        return "";
    }

    public static void probeMcp(final CsConfig cfg, final CsProfiles.Machine m, final CsProfiles.Account acc, final CancelFlag cf, final ProbeCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            McpState st = new McpState();
            try {
                String tok7788 = tok7788For(m, acc);
                String mcpTok = mcpTokFor(m, acc);
                String pat = acc == null ? "" : acc.pat;
                String base7788 = resolve7788Base(m, tok7788);
                if (cf != null && cf.cancelled) return;

                boolean serverSawRunning = false;
                if (!base7788.isEmpty()) {
                    ExecRes sr = exec7788(base7788, tok7788, "if [ -x \"$HOME/.raphael-mcp/mcpctl.sh\" ]; then bash \"$HOME/.raphael-mcp/mcpctl.sh\" status; else echo NO_MCP; fi", 15, cf);
                    if (cf != null && cf.cancelled) return;
                    if (sr.ok) {
                        if (sr.out.contains("NO_MCP") || sr.out.contains("STOPPED")) {
                            final McpState offSt = new McpState();
                            offSt.running = false;
                            offSt.detail = "Kapali";
                            h.post(() -> cb.onDone(offSt));
                            return;
                        }
                        serverSawRunning = sr.out.contains("RUNNING");
                        String u = CsConfig.normUrl(parseLineVal(sr.out, "URL:"));
                        String cfu = CsConfig.normUrl(parseLineVal(sr.out, "CF_URL:"));
                        String tk = parseLineVal(sr.out, "TOKEN:");
                        if (!u.isEmpty()) m.mcpUrl = u;
                        else if (!m.csName.isEmpty()) m.mcpUrl = CsProfiles.defMcpUrl(m.csName);
                        if (!cfu.isEmpty()) m.mcpCfUrl = cfu;
                        if (!tk.isEmpty()) { m.mcpToken = tk; mcpTok = tk; }
                        if (!m.id.isEmpty()) cfg.profiles.saveMachine(m);
                        if (serverSawRunning && !pat.isEmpty() && !m.csName.isEmpty()) {
                            CsTunnel.ensurePublic(pat, m.csName, MCP_PORT);
                        }
                    }
                }
                if (cf != null && cf.cancelled) return;
                String devBase = !m.mcpUrl.isEmpty() ? m.mcpUrl : CsProfiles.defMcpUrl(m.csName);
                if (mcpTok.isEmpty() || (m.mcpCfUrl.isEmpty() && devBase.isEmpty())) {
                    final McpState offSt = new McpState();
                    offSt.running = false;
                    offSt.detail = "Kapali";
                    h.post(() -> cb.onDone(offSt));
                    return;
                }
                st = testAndBuildState(m.mcpCfUrl, devBase, mcpTok);
                if (!st.running && serverSawRunning) {
                    Thread.sleep(1500);
                    if (cf != null && cf.cancelled) return;
                    st = testAndBuildState(m.mcpCfUrl, devBase, mcpTok);
                }
                if (!st.running) st.detail = serverSawRunning ? "Acik ancak dis test yanit vermedi" : "Kapali";
            } catch (Exception e) {
                st.running = false;
                st.detail = "Test hatasi";
            }
            final McpState fst = st;
            if (cf == null || !cf.cancelled) h.post(() -> cb.onDone(fst));
        }).start();
    }

    public static void startMcp(final CsConfig cfg, final CsProfiles.Machine m, final CsProfiles.Account acc, final CancelFlag cf, final StepCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                if (m == null || (m.csName.isEmpty() && m.bestUrl().isEmpty())) {
                    h.post(() -> cb.onDone(false, new McpState(), "Codespace adi veya URL eksik"));
                    return;
                }
                String pat = acc == null ? "" : acc.pat;
                String tok7788 = tok7788For(m, acc);

                if (!m.csName.isEmpty() && !pat.isEmpty()) {
                    h.post(() -> cb.onStep("Codespace VM durumu kontrol ediliyor..."));
                    String vm = queryVmStateSync(pat, m.csName);
                    if (cf != null && cf.cancelled) return;
                    if ("Shutdown".equalsIgnoreCase(vm) || "Stopped".equalsIgnoreCase(vm)) {
                        h.post(() -> cb.onStep("Codespace VM baslatiliyor..."));
                        if (!startVmSync(pat, m.csName)) {
                            h.post(() -> cb.onDone(false, new McpState(), "Codespace VM baslatilamadi"));
                            return;
                        }
                        vm = "Starting";
                    }
                    if (!"Available".equalsIgnoreCase(vm) && !vm.isEmpty()) {
                        long t0 = System.currentTimeMillis();
                        while (!"Available".equalsIgnoreCase(vm)) {
                            if (cf != null && cf.cancelled) return;
                            long sec = (System.currentTimeMillis() - t0) / 1000;
                            if (sec > 200) {
                                h.post(() -> cb.onDone(false, new McpState(), "VM acilma zaman asimi"));
                                return;
                            }
                            final String sMsg = "VM aciliyor (" + vm + ")... " + sec + " sn";
                            h.post(() -> cb.onStep(sMsg));
                            Thread.sleep(3500);
                            vm = queryVmStateSync(pat, m.csName);
                            if ("Shutdown".equalsIgnoreCase(vm) || "Stopped".equalsIgnoreCase(vm)) {
                                final String failVm = vm;
                                h.post(() -> cb.onDone(false, new McpState(), "VM acilamadi (" + failVm + ")"));
                                return;
                            }
                        }
                    }
                }
                if (cf != null && cf.cancelled) return;

                if (tok7788.isEmpty()) {
                    h.post(() -> cb.onDone(false, new McpState(), "Once bu makine icin sunucu (7788) kurulmali veya token girilmeli"));
                    return;
                }
                h.post(() -> cb.onStep("Codespaces sunucusu (7788) kontrol ediliyor..."));
                String base7788 = resolve7788Base(m, tok7788);
                if (base7788.isEmpty() && !pat.isEmpty() && !m.csName.isEmpty()) {
                    long t0 = System.currentTimeMillis();
                    long lastPort = -100;
                    while (base7788.isEmpty()) {
                        if (cf != null && cf.cancelled) return;
                        long sec = (System.currentTimeMillis() - t0) / 1000;
                        if (sec > 90) break;
                        if (sec - lastPort >= 8) {
                            lastPort = sec;
                            CsTunnel.ensurePublic(pat, m.csName, 7788);
                        }
                        final String sMsg = "Sunucu (7788) bekleniyor... " + sec + " sn";
                        h.post(() -> cb.onStep(sMsg));
                        base7788 = resolve7788Base(m, tok7788);
                        if (!base7788.isEmpty()) break;
                        Thread.sleep(3000);
                    }
                }
                if (base7788.isEmpty()) {
                    h.post(() -> cb.onDone(false, new McpState(), "7788 sunucusuna erisilemedi. Once bu Codespace'e Raphael sunucusu kurun."));
                    return;
                }
                if (cf != null && cf.cancelled) return;

                String mcpTok = mcpTokFor(m, acc);
                if (mcpTok.isEmpty()) mcpTok = CsCrypto.randomHex32();
                m.token = tok7788;
                m.live = base7788;
                m.mcpToken = mcpTok;
                if (!m.csName.isEmpty()) m.mcpUrl = CsProfiles.defMcpUrl(m.csName);
                cfg.profiles.saveMachine(m);

                h.post(() -> cb.onStep("Bagimsiz MCP sunucusu (7789) baslatiliyor..."));
                String srvCode = CsGhApi.readAsset("mcp_server.py");
                String ctlCode = CsGhApi.readAsset("mcpctl.sh");
                if (srvCode == null || ctlCode == null) {
                    h.post(() -> cb.onDone(false, new McpState(), "APK icinde MCP sunucu dosyalari bulunamadi"));
                    return;
                }
                String b64Srv = Base64.encodeToString(srvCode.getBytes("UTF-8"), Base64.NO_WRAP);
                String b64Ctl = Base64.encodeToString(ctlCode.getBytes("UTF-8"), Base64.NO_WRAP);
                String deployCmd = "python3 - <<'PY'\nimport os, base64\n"
                    + "M = os.path.expanduser('~/.raphael-mcp')\n"
                    + "os.makedirs(M + '/jobs', exist_ok=True)\n"
                    + "os.makedirs(M + '/undo', exist_ok=True)\n"
                    + "open(M + '/mcp_server.py', 'wb').write(base64.b64decode('" + b64Srv + "'))\n"
                    + "open(M + '/mcpctl.sh', 'wb').write(base64.b64decode('" + b64Ctl + "'))\n"
                    + "os.chmod(M + '/mcpctl.sh', 0o755)\n"
                    + "PY\n"
                    + "RPH_MCP_TOKEN_OVERRIDE='" + mcpTok + "' bash \"$HOME/.raphael-mcp/mcpctl.sh\" start";
                ExecRes er = exec7788(base7788, tok7788, deployCmd, 60, cf);
                if (cf != null && cf.cancelled) return;
                if (!er.ok && !er.out.contains("MCP_OK")) {
                    final String err = er.err.isEmpty() ? er.out : er.err;
                    h.post(() -> cb.onDone(false, new McpState(), "MCP baslatilamadi: " + err));
                    return;
                }

                String devUrl = CsConfig.normUrl(parseLineVal(er.out, "URL:"));
                String cfUrl = CsConfig.normUrl(parseLineVal(er.out, "CF_URL:"));
                String outTok = parseLineVal(er.out, "TOKEN:");
                if (!devUrl.isEmpty()) m.mcpUrl = devUrl;
                if (!cfUrl.isEmpty()) m.mcpCfUrl = cfUrl;
                if (!outTok.isEmpty()) m.mcpToken = outTok;

                if (!pat.isEmpty() && !m.csName.isEmpty()) {
                    h.post(() -> cb.onStep("Port 7789 ve dis tunel ayarlaniyor..."));
                    CsTunnel.ensurePublic(pat, m.csName, MCP_PORT);
                }
                if (m.mcpCfUrl.isEmpty()) {
                    for (int k = 0; k < 7; k++) {
                        if (cf != null && cf.cancelled) return;
                        Thread.sleep(2000);
                        ExecRes sr = exec7788(base7788, tok7788, "bash \"$HOME/.raphael-mcp/mcpctl.sh\" status", 10, cf);
                        String c2 = CsConfig.normUrl(parseLineVal(sr.out, "CF_URL:"));
                        if (!c2.isEmpty()) { m.mcpCfUrl = c2; break; }
                    }
                }
                cfg.profiles.saveMachine(m);
                if (cf != null && cf.cancelled) return;

                h.post(() -> cb.onStep("MCP linki canli test ediliyor..."));
                String testDev = !m.mcpUrl.isEmpty() ? m.mcpUrl : CsProfiles.defMcpUrl(m.csName);
                McpState st = new McpState();
                for (int attempt = 0; attempt < 6; attempt++) {
                    if (cf != null && cf.cancelled) return;
                    st = testAndBuildState(m.mcpCfUrl, testDev, m.mcpToken);
                    if (st.running && (st.cfOk || m.mcpCfUrl.isEmpty())) break;
                    Thread.sleep(2000);
                }
                final McpState fst = st;
                if (fst.running) {
                    h.post(() -> cb.onDone(true, fst, fst.detail));
                } else {
                    h.post(() -> cb.onDone(false, fst, "MCP baslatildi ancak canli test basarisiz oldu (" + fst.detail + ")"));
                }
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                if (cf == null || !cf.cancelled) h.post(() -> cb.onDone(false, new McpState(), msg));
            }
        }).start();
    }

    public static void stopMcp(final CsConfig cfg, final CsProfiles.Machine m, final CsProfiles.Account acc, final CancelFlag cf, final StepCb cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                String tok7788 = tok7788For(m, acc);
                String base7788 = resolve7788Base(m, tok7788);
                if (!base7788.isEmpty()) {
                    h.post(() -> cb.onStep("MCP sunucusu durduruluyor..."));
                    exec7788(base7788, tok7788, "if [ -f \"$HOME/.raphael-mcp/mcpctl.sh\" ]; then bash \"$HOME/.raphael-mcp/mcpctl.sh\" stop; else echo MCP_STOPPED; fi", 20, cf);
                }
                if (m != null) {
                    m.mcpCfUrl = "";
                    if (!m.id.isEmpty()) cfg.profiles.saveMachine(m);
                }
                McpState st = new McpState();
                st.running = false;
                st.detail = "Kapali";
                h.post(() -> cb.onDone(true, st, "MCP sunucusu kapatildi"));
            } catch (Exception e) {
                h.post(() -> cb.onDone(false, new McpState(), e.getMessage() == null ? "Durdurma hatasi" : e.getMessage()));
            }
        }).start();
    }

    private static String queryVmStateSync(String pat, String csName) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/user/codespaces/" + java.net.URLEncoder.encode(csName, "UTF-8").replace("+", "%20")).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Authorization", "Bearer " + pat.trim());
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            c.setRequestProperty("User-Agent", "Raphael-Android");
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if (in != null) { byte[] b = new byte[4096]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); in.close(); }
            c.disconnect();
            if (code == 200) return new JSONObject(bo.toString("UTF-8")).optString("state", "");
        } catch (Exception ignored) {}
        return "";
    }

    private static boolean startVmSync(String pat, String csName) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/user/codespaces/" + java.net.URLEncoder.encode(csName, "UTF-8").replace("+", "%20") + "/start").openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            c.setRequestMethod("POST");
            c.setRequestProperty("Authorization", "Bearer " + pat.trim());
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            c.setRequestProperty("User-Agent", "Raphael-Android");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(0);
            int code = c.getResponseCode();
            c.disconnect();
            return code == 200 || code == 202;
        } catch (Exception ignored) {}
        return false;
    }
}
