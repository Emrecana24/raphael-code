package com.raphael.app.codespaces;
import android.content.Context;
import android.os.*;
import java.io.File;
import java.util.*;
public class CsManager {
    public interface Host {
        void csAcquireWake();
        void csReleaseWake();
        boolean csIsGenerating();
        String csChatId();
        void csUpdateStatus();
        void csSendFollowup(String full, String shown, List<File> files);
        void csToast(String msg);
        void csAlert(String title, String msg);
        void csUiApproval(List<CsProtocol.Action> actions);
        void csUiExecDone(List<CsProtocol.ExecResult> res, boolean sentBack);
        void csUiChanged();
    }
    public interface DoneCb { void done(List<CsProtocol.ExecResult> res); }
    public interface VmCb { void onStep(String msg); void onDone(boolean ok, String msg); }
    private final Context ctx;
    private final Host host;
    private final Handler h = new Handler(Looper.getMainLooper());
    public final CsConfig cfg;
    public boolean mode = false, running = false, canUndo = false, panelOpen = false, vmBusy = false;
    public String curCwd = "/workspaces", pendingChatId = null, stage = "", vmStage = "", lastVmErr = "";
    public int autoTurns = 0;
    public List<CsProtocol.Action> pendingActions = null;
    private CsClient.Runner activeRunner = null;
    private int opSeq = 0, vmSeq = 0;
    public CsManager(Context c, Host h) { ctx = c.getApplicationContext(); host = h; cfg = new CsConfig(ctx); CsGhApi.appCtx = ctx; }
    public boolean isBgActive() { return mode || running || vmBusy; }
    public boolean isBarVisible() { return mode || running || vmBusy || panelOpen; }
    public void openBarOnly() { panelOpen = true; host.csUiChanged(); host.csUpdateStatus(); }
    public void closeBarOnly() { panelOpen = false; host.csUiChanged(); host.csUpdateStatus(); }
    public void reset() {
        opSeq++; vmSeq++; if (activeRunner != null) { activeRunner.cancel(); activeRunner = null; }
        mode = false; running = false; canUndo = false; panelOpen = false; vmBusy = false; autoTurns = 0; stage = ""; vmStage = ""; lastVmErr = "";
        pendingActions = null; pendingChatId = null; host.csUiChanged();
    }
    public void syncServerGist(final CsProfiles.Machine m) {
        final CsProfiles.Account acc = cfg.profiles.accountFor(m); if (acc == null || acc.pat.isEmpty() || m == null || m.token.isEmpty()) return;
        CsGhApi.ensureTunnelGist(acc.pat, acc.gistId, (ok, gid, msg) -> {
            if (!ok || gid.isEmpty()) return;
            if (!gid.equals(acc.gistId)) { acc.gistId = gid; cfg.profiles.saveAccount(acc); }
            CsGhApi.pushGistToServer(m.bestUrl(), m.token, gid, acc.pat);
        });
    }
    public void connectMachine(CsProfiles.Machine m, String liveUrl, String cfUrl, String task) {
        connectMachine(m, liveUrl, cfUrl, "", task);
    }
    public void connectMachine(CsProfiles.Machine m, String liveUrl, String cfUrl, String cwd, String task) {
        if (m == null) return;
        if (cwd != null && !cwd.isEmpty()) curCwd = cwd;
        else if (!m.repo.isEmpty() && m.repo.contains("/")) curCwd = "/workspaces/" + m.repo.substring(m.repo.indexOf('/') + 1);
        String lu = CsConfig.normUrl(liveUrl), cu = CsConfig.normUrl(cfUrl);
        if (!lu.isEmpty()) m.live = lu;
        if (!cu.isEmpty() && !cu.equals(lu)) m.tunnelUrl = cu;
        cfg.profiles.saveMachine(m); cfg.profiles.setActive(m.id); panelOpen = true; syncServerGist(m); activate(task);
    }
    public void startOnly(final CsProfiles.Machine m, final VmCb cb) {
        if (m == null || m.csName.isEmpty()) { if (cb != null) cb.onDone(false, "Codespace adi eksik"); return; }
        final CsProfiles.Account acc = cfg.profiles.accountFor(m); final String pat = acc == null ? "" : acc.pat;
        if (pat.isEmpty()) { if (cb != null) cb.onDone(false, "GitHub PAT gerekli"); return; }
        final int seq = ++vmSeq; vmBusy = true; panelOpen = true; lastVmErr = ""; vmStage = "Codespace kontrol ediliyor...";
        host.csAcquireWake(); host.csUiChanged(); host.csUpdateStatus(); if (cb != null) cb.onStep(vmStage);
        CsGhApi.getCodespace(pat, m.csName, (ok, st, msg) -> {
            if (seq != vmSeq) return;
            if (ok && "Available".equalsIgnoreCase(st)) { vmEnd(seq, true, "Codespace VM acik (sunucusuz): " + m.display(), cb); return; }
            if (ok && ("Starting".equalsIgnoreCase(st) || "Queued".equalsIgnoreCase(st) || "Rebuilding".equalsIgnoreCase(st))) {
                vmStep(seq, "VM aciliyor (" + st + ")...", cb); waitVmOnly(seq, pat, m.csName, m.display(), System.currentTimeMillis(), cb); return;
            }
            vmStep(seq, "Codespace aktiflestiriliyor...", cb);
            CsGhApi.startCodespace(pat, m.csName, (ok2, st2, msg2) -> {
                if (seq != vmSeq) return;
                if (!ok2) { vmEnd(seq, false, msg2, cb); return; }
                vmStep(seq, "VM baslatildi (" + st2 + "), acilmasi bekleniyor...", cb);
                waitVmOnly(seq, pat, m.csName, m.display(), System.currentTimeMillis(), cb);
            });
        });
    }
    private void waitVmOnly(final int seq, final String pat, final String csName, final String label, final long t0, final VmCb cb) {
        h.postDelayed(() -> {
            if (seq != vmSeq) return;
            long sec = (System.currentTimeMillis() - t0) / 1000;
            if (sec > 240) { vmEnd(seq, false, "VM acilma zaman asimi (240 sn)", cb); return; }
            CsGhApi.getCodespace(pat, csName, (ok, st, msg) -> {
                if (seq != vmSeq) return;
                if (!ok) { vmStep(seq, "Durum soruluyor (" + msg + ") " + sec + " sn", cb); waitVmOnly(seq, pat, csName, label, t0, cb); return; }
                if ("Available".equalsIgnoreCase(st)) { vmEnd(seq, true, "Codespace aktif (sunucusuz): " + label, cb); return; }
                if ("Shutdown".equalsIgnoreCase(st) || "Stopped".equalsIgnoreCase(st)) { vmEnd(seq, false, "VM acilamadi (" + st + ")", cb); return; }
                vmStep(seq, "VM aciliyor (" + st + ")... " + sec + " sn", cb); waitVmOnly(seq, pat, csName, label, t0, cb);
            });
        }, 3500);
    }
    public void createAndStartCodespace(final CsProfiles.Account acc, final CsGhApi.RepoInfo repo, final String branch, final String machineType, final boolean withServer, final boolean commitDev, final boolean emptyRepo, final String devPath, final String task, final VmCb cb) {
        if (acc == null || acc.pat.isEmpty() || repo == null) { if (cb != null) cb.onDone(false, "Hesap veya repo eksik"); return; }
        final int seq = ++vmSeq; vmBusy = true; panelOpen = true; lastVmErr = "";
        vmStage = withServer ? "Gist tunel kontrol ediliyor..." : "Codespace olusturuluyor (sunucusuz)...";
        host.csAcquireWake(); host.csUiChanged(); host.csUpdateStatus(); if (cb != null) cb.onStep(vmStage);
        if (!withServer) {
            CsGhApi.createCodespace(acc.pat, repo.owner, repo.name, branch, machineType, "", "", (ok, cs, msg) -> {
                if (seq != vmSeq) return;
                if (!ok || cs == null) { vmEnd(seq, false, msg, cb); return; }
                vmStep(seq, "VM olusturuldu (" + cs.name + "), acilmasi bekleniyor...", cb);
                waitVmOnly(seq, acc.pat, cs.name, repo.name, System.currentTimeMillis(), cb);
            });
            return;
        }
        acc.ensureSeed(); cfg.profiles.saveAccount(acc);
        CsGhApi.ensureTunnelGist(acc.pat, acc.gistId, (gok, gid, gmsg) -> {
            if (seq != vmSeq) return;
            if (!gok || gid.isEmpty()) { vmEnd(seq, false, "Gist hazirlanamadi: " + gmsg, cb); return; }
            if (!gid.equals(acc.gistId)) { acc.gistId = gid; cfg.profiles.saveAccount(acc); }
            vmStep(seq, "Boot sirri (RPH_CS_BOOT) sifrelenip yaziliyor...", cb);
            CsGhApi.ensureBootSecret(acc.pat, acc.bootSeed, gid, repo.id, (sok, smsg) -> {
                if (seq != vmSeq) return;
                if (!sok) { vmEnd(seq, false, smsg, cb); return; }
                Runnable doCreate = () -> {
                    if (seq != vmSeq) return;
                    vmStep(seq, "Codespace olusturuluyor (" + repo.name + ")...", cb);
                    CsGhApi.createCodespace(acc.pat, repo.owner, repo.name, branch, machineType, devPath, "", (cok, rcs, cmsg) -> {
                        if (seq != vmSeq) return;
                        if (!cok || rcs == null || rcs.name.isEmpty()) { vmEnd(seq, false, cmsg, cb); return; }
                        CsProfiles.Machine m = new CsProfiles.Machine();
                        m.label = repo.name; m.csName = rcs.name; m.repo = repo.fullName; m.accountId = acc.id;
                        m.url = CsProfiles.defUrl(rcs.name); m.token = acc.deriveToken(rcs.name);
                        cfg.profiles.saveMachine(m); cfg.profiles.setActive(m.id);
                        vmStep(seq, "VM olusturuldu (" + rcs.name + "), acilmasi bekleniyor...", cb);
                        waitVm(seq, acc, gid, m, task, System.currentTimeMillis(), 210, cb);
                    });
                };
                if (commitDev) {
                    vmStep(seq, "Repoya .devcontainer ekleniyor...", cb);
                    CsGhApi.commitDevcontainer(acc.pat, repo.owner, repo.name, branch, emptyRepo, devPath, (dok, dmsg) -> {
                        if (seq != vmSeq) return;
                        if (!dok) { vmEnd(seq, false, "Devcontainer eklenemedi: " + dmsg, cb); return; }
                        h.postDelayed(doCreate, 1500);
                    });
                } else doCreate.run();
            });
        });
    }
    public void startAndConnect(final CsProfiles.Machine m, final String task, final VmCb cb) {
        if (m == null || m.csName.isEmpty()) { if (cb != null) cb.onDone(false, "Codespace adi eksik"); return; }
        final CsProfiles.Account acc = cfg.profiles.accountFor(m); final String pat = acc == null ? "" : acc.pat;
        if (pat.isEmpty()) { if (cb != null) cb.onDone(false, "Bu makine icin GitHub PAT gerekli"); return; }
        if (m.url.isEmpty() && m.tunnelUrl.isEmpty()) m.url = CsProfiles.defUrl(m.csName);
        if (m.token.isEmpty() && acc != null && !acc.bootSeed.isEmpty()) {
            String dt = acc.deriveToken(m.csName);
            if (!dt.isEmpty()) { m.token = dt; cfg.profiles.saveMachine(m); }
        }
        if (m.token.isEmpty()) { if (cb != null) cb.onDone(false, "Once makine icin Sunucu Tokeni kaydedin"); return; }
        final int seq = ++vmSeq; vmBusy = true; panelOpen = true; lastVmErr = ""; vmStage = "Codespace durumu kontrol ediliyor...";
        host.csAcquireWake(); host.csUiChanged(); host.csUpdateStatus(); if (cb != null) cb.onStep(vmStage);
        CsGhApi.ensureTunnelGist(pat, acc.gistId, (gok, gid, gmsg) -> {
            if (seq != vmSeq) return;
            if (gok && !gid.isEmpty() && !gid.equals(acc.gistId)) { acc.gistId = gid; cfg.profiles.saveAccount(acc); }
            final String useGid = gok ? gid : "";
            final String gistWarn = gok ? "" : " (Gist yok: " + gmsg + ")";
            CsGhApi.getCodespace(pat, m.csName, (ok, st, msg) -> {
                if (seq != vmSeq) return;
                if (ok && "Available".equalsIgnoreCase(st)) { vmStep(seq, "VM acik, sunucu/tunel kontrol ediliyor..." + gistWarn, cb); waitHealth(seq, acc, useGid, m, task, System.currentTimeMillis(), 150, new WaitState(), cb); return; }
                if (ok && ("Starting".equalsIgnoreCase(st) || "Queued".equalsIgnoreCase(st) || "Rebuilding".equalsIgnoreCase(st) || "Creating".equalsIgnoreCase(st))) { vmStep(seq, "VM aciliyor (" + st + ")...", cb); waitVm(seq, acc, useGid, m, task, System.currentTimeMillis(), 150, cb); return; }
                m.tunnelUrl = ""; m.live = ""; cfg.profiles.saveMachine(m);
                vmStep(seq, "Codespace baslatiliyor...", cb);
                CsGhApi.startCodespace(pat, m.csName, (ok2, st2, msg2) -> {
                    if (seq != vmSeq) return;
                    if (!ok2) { vmEnd(seq, false, msg2, cb); return; }
                    vmStep(seq, "VM baslatildi (" + st2 + "), acilmasi bekleniyor...", cb);
                    waitVm(seq, acc, useGid, m, task, System.currentTimeMillis(), 150, cb);
                });
            });
        });
    }
    private void vmStep(int seq, String s, VmCb cb) { if (seq != vmSeq) return; vmStage = s; host.csUpdateStatus(); if (cb != null) cb.onStep(s); }
    private void vmEnd(int seq, boolean ok, String msg, VmCb cb) {
        if (seq != vmSeq) return; vmBusy = false; vmStage = ""; if (!ok) lastVmErr = msg;
        if (!host.csIsGenerating() && !running) host.csReleaseWake();
        host.csUiChanged(); host.csUpdateStatus();
        if (cb != null) cb.onDone(ok, msg);
        if (!ok) host.csAlert("Codespaces Hatasi", msg);
    }
    private void waitVm(final int seq, final CsProfiles.Account acc, final String gid, final CsProfiles.Machine m, final String task, final long t0, final int healthMaxSec, final VmCb cb) {
        h.postDelayed(() -> {
            if (seq != vmSeq) return;
            long sec = (System.currentTimeMillis() - t0) / 1000;
            if (sec > 240) { vmEnd(seq, false, "VM acilma zaman asimi (240 sn)", cb); return; }
            CsGhApi.getCodespace(acc.pat, m.csName, (ok, st, msg) -> {
                if (seq != vmSeq) return;
                if (!ok) { vmStep(seq, "Durum tekrar soruluyor (" + msg + ") " + sec + " sn", cb); waitVm(seq, acc, gid, m, task, t0, healthMaxSec, cb); return; }
                if ("Available".equalsIgnoreCase(st)) { vmStep(seq, "VM acildi! Sunucu ve tunel kuruluyor...", cb); waitHealth(seq, acc, gid, m, task, System.currentTimeMillis(), healthMaxSec, new WaitState(), cb); return; }
                if ("Shutdown".equalsIgnoreCase(st) || "Stopped".equalsIgnoreCase(st)) { vmEnd(seq, false, "VM baslatilamadi (" + st + ")", cb); return; }
                vmStep(seq, "VM aciliyor (" + st + ")... " + sec + " sn", cb); waitVm(seq, acc, gid, m, task, t0, healthMaxSec, cb);
            });
        }, 3500);
    }
    /** Baglanti beklerken durum: port acma denemeleri ve son hata. */
    private static class WaitState { boolean portOk = false, portBusy = false; int portTries = 0; long lastPortSec = -100; String portMsg = "", portLog = ""; }

    private void waitHealth(final int seq, final CsProfiles.Account acc, final String gid, final CsProfiles.Machine m, final String task, final long t0, final int maxWaitSec, final WaitState ws, final VmCb cb) {
        if (seq != vmSeq) return;
        final long sec = (System.currentTimeMillis() - t0) / 1000;
        // 1) Port 7788'i telefondan herkese ac (Tunnel API). Her baglanista tekrarlanir: kapanip acilinca port tekrar private olabilir.
        if (!ws.portOk && !ws.portBusy && ws.portTries < 8 && (ws.portTries == 0 || sec - ws.lastPortSec >= 7) && acc != null && !acc.pat.isEmpty()) {
            ws.portBusy = true; ws.portTries++; ws.lastPortSec = sec;
            final String pat = acc.pat, csn = m.csName;
            new Thread(() -> {
                final CsTunnel.Res r = CsTunnel.ensurePublic(pat, csn, 7788);
                h.post(() -> { ws.portBusy = false; ws.portMsg = r.msg; ws.portLog = r.log; if (r.ok) ws.portOk = true; });
            }).start();
        }
        // 2) Saglik kontrolu: once kalici app.github.dev, sonra (varsa) yedek tunel
        final Runnable tryEndpoints = () -> {
            final String cand1 = !m.url.isEmpty() ? m.url : m.tunnelUrl;
            final String cand2 = (!m.url.isEmpty() && !m.tunnelUrl.isEmpty() && !m.tunnelUrl.equals(m.url)) ? m.tunnelUrl : "";
            CsGhApi.healthCheck(cand1, m.token, (ok, cwd, undo, cfUrl, msg) -> {
                if (seq != vmSeq) return;
                if (ok) { onHealthHit(seq, m, cand1, cfUrl, cwd, undo, task, cb); return; }
                if (!cand2.isEmpty()) {
                    CsGhApi.healthCheck(cand2, m.token, (ok2, cwd2, undo2, cf2, msg2) -> {
                        if (seq != vmSeq) return;
                        if (ok2) { onHealthHit(seq, m, cand2, cf2, cwd2, undo2, task, cb); return; }
                        afterHealthMiss(seq, acc, gid, m, task, t0, sec, maxWaitSec, ws, msg + " | yedek: " + msg2, cb);
                    });
                } else afterHealthMiss(seq, acc, gid, m, task, t0, sec, maxWaitSec, ws, msg, cb);
            });
        };
        // 3) Yedek yol: Gist'teki cloudflared adresi (sadece taze ise)
        if (!gid.isEmpty() && acc != null && !acc.pat.isEmpty() && (sec % 2 == 0 || sec < 8)) {
            CsGhApi.readTunnelMap(acc.pat, gid, (mok, map, mmsg) -> {
                if (seq != vmSeq) return;
                CsGhApi.TunnelInfo ti = map.get(m.csName);
                long nowS = System.currentTimeMillis() / 1000;
                if (ti != null && !ti.url.isEmpty()) {
                    String gu = CsConfig.normUrl(ti.url);
                    if (gu.contains("trycloudflare.com") && (nowS - ti.ts) < 3600 && !gu.equals(m.tunnelUrl)) { m.tunnelUrl = gu; cfg.profiles.saveMachine(m); }
                }
                tryEndpoints.run();
            });
        } else tryEndpoints.run();
    }
    private void onHealthHit(int seq, CsProfiles.Machine m, String liveUrl, String cfUrl, String cwd, int undo, String task, VmCb cb) {
        if (seq != vmSeq) return;
        vmBusy = false; vmStage = ""; if (!cwd.isEmpty()) curCwd = cwd; canUndo = undo > 0;
        String lu = CsConfig.normUrl(liveUrl), cu = CsConfig.normUrl(cfUrl);
        m.live = lu;                                   // dogrulanmis calisan adres
        if (!cu.isEmpty() && !cu.equals(lu)) m.tunnelUrl = cu;
        cfg.profiles.saveMachine(m); cfg.profiles.setActive(m.id); syncServerGist(m);
        host.csUiChanged(); host.csUpdateStatus();
        if (cb != null) cb.onDone(true, "Baglandi: " + m.display());
        if (!host.csIsGenerating()) activate(task); else if (!running) host.csReleaseWake();
    }
    private void afterHealthMiss(int seq, CsProfiles.Account acc, String gid, CsProfiles.Machine m, String task, long t0, long sec, int maxWaitSec, final WaitState ws, String msg, VmCb cb) {
        // Port acildi ama adres hala private/404 donuyorsa: bir sure sonra portu yeniden ac
        if (ws.portOk && !ws.portBusy && sec - ws.lastPortSec >= 25 && ws.portTries < 8 && (msg.contains("private") || msg.contains("404") || msg.contains("Port")))
            ws.portOk = false;
        if (msg.contains("Token hatali") && sec > 25) {
            vmEnd(seq, false, "Sunucu calisiyor ama token uyusmuyor. Codespaces secret'i (RPH_CS_BOOT) bu makineyle eslesmiyor olabilir: makineyi 'Sunucu kur ve bagla' ile yeniden ekle.", cb);
            return;
        }
        if (sec > maxWaitSec) {
            String why = ws.portOk ? "Port public yapildi ama sunucu yanit vermedi. Codespace icinde sunucu baslamamis olabilir (repoda .raphael/ ve devcontainer var mi? RPH_CS_BOOT secret'i var mi?)"
                                   : "Port acilamadi: " + (ws.portMsg.isEmpty() ? "deneme yapilamadi" : ws.portMsg);
            vmEnd(seq, false, "Baglanti kurulamadi.\n" + why + "\nSon yanit: " + msg + (ws.portLog.isEmpty() ? "" : "\n[" + ws.portLog + "]"), cb);
            return;
        }
        String ps = ws.portOk ? "port acik" : (ws.portBusy ? "port aciliyor" : (ws.portMsg.isEmpty() ? "port bekleniyor" : ws.portMsg));
        vmStep(seq, "Sunucu bekleniyor (" + ps + ") " + sec + " sn", cb);
        h.postDelayed(() -> waitHealth(seq, acc, gid, m, task, t0, maxWaitSec, ws, cb), 3000);
    }
    public void stopMachine(final CsProfiles.Machine m, final VmCb cb) {
        if (m == null || m.csName.isEmpty()) { if (cb != null) cb.onDone(false, "Codespace adi eksik"); return; }
        String pat = cfg.profiles.patFor(m); if (pat.isEmpty()) { if (cb != null) cb.onDone(false, "GitHub PAT gerekli"); return; }
        if (mode && m.id.equals(cfg.profiles.activeId())) deactivate(false, false);
        m.tunnelUrl = ""; m.live = ""; cfg.profiles.saveMachine(m);
        final int seq = ++vmSeq; vmBusy = true; panelOpen = true; vmStage = "Codespace durduruluyor...";
        host.csUiChanged(); host.csUpdateStatus(); if (cb != null) cb.onStep(vmStage);
        CsGhApi.stopCodespace(pat, m.csName, (ok, st, msg) -> vmEnd(seq, ok, ok ? "Codespace durduruluyor (" + st + ")" : msg, cb));
    }
    public void deleteMachine(final CsProfiles.Machine m, final VmCb cb) {
        if (m == null || m.csName.isEmpty()) { if (cb != null) cb.onDone(false, "Codespace adi eksik"); return; }
        String pat = cfg.profiles.patFor(m); if (pat.isEmpty()) { if (cb != null) cb.onDone(false, "GitHub PAT gerekli"); return; }
        if (mode && m.id.equals(cfg.profiles.activeId())) deactivate(false, false);
        final int seq = ++vmSeq; vmBusy = true; panelOpen = true; vmStage = "Codespace siliniyor...";
        host.csUiChanged(); host.csUpdateStatus(); if (cb != null) cb.onStep(vmStage);
        CsGhApi.deleteCodespace(pat, m.csName, (ok, st, msg) -> {
            if (ok && !m.id.isEmpty()) cfg.profiles.deleteMachine(m.id);
            vmEnd(seq, ok, ok ? "Codespace silindi: " + m.display() : msg, cb);
        });
    }
    public void cancelVmOp() { vmSeq++; vmBusy = false; vmStage = ""; if (!host.csIsGenerating() && !running) host.csReleaseWake(); host.csUiChanged(); host.csUpdateStatus(); }
    public void activate(String task) {
        mode = true; panelOpen = true; autoTurns = 0; pendingActions = null; pendingChatId = null;
        host.csUiChanged(); host.csUpdateStatus();
        String full = CsProtocol.buildAttachPrompt(ctx, curCwd, cfg.isAuto(), cfg.isUnlimited(), task);
        String shown = "\ud83d\udd0c /codespaces aktif \u00b7 codespaces_mcp.md" + (task == null || task.trim().isEmpty() ? "" : "\n" + task.trim());
        host.csSendFollowup(full, shown, null);
    }
    public void deactivate(boolean notify, boolean hasMsgs) {
        opSeq++; if (activeRunner != null) { activeRunner.cancel(); activeRunner = null; }
        mode = false; running = false; canUndo = false; panelOpen = false; autoTurns = 0; stage = "";
        pendingActions = null; pendingChatId = null; host.csUiChanged(); host.csUpdateStatus();
        if (notify && hasMsgs && !host.csIsGenerating()) host.csSendFollowup("[Sistem Bilgisi]: /codespaces MCP baglantisi kapatildi. Artik cs-mcp komut bloklari yazma; normal sohbete devam et.", "\ud83d\udd0c /codespaces kapatildi", null);
        else if (notify) host.csToast("Codespaces modu kapatildi");
    }
    public boolean handleAiReply(String md, Runnable uiDone) {
        if (!mode) return false;
        List<CsProtocol.Action> acts = CsProtocol.parseActions(md);
        if (acts.isEmpty()) { autoTurns = 0; return false; }
        boolean hasMut = CsProtocol.hasMutating(acts);
        int md2 = cfg.getMode();
        if (!hasMut || md2 == CsConfig.MODE_FULL || (md2 == CsConfig.MODE_FREE && autoTurns < 8)) { uiDone.run(); execute(acts, true, hasMut, null); return true; }
        autoTurns = 0; pendingChatId = host.csChatId(); pendingActions = acts; uiDone.run(); host.csUiApproval(acts); host.csUpdateStatus(); return true;
    }
    public void execute(List<CsProtocol.Action> acts, final boolean sendBack, final boolean countTurn, final DoneCb cb) {
        if (running) { host.csToast("Codespaces komutu zaten calisiyor"); return; }
        final String tc = host.csChatId(); final int seq = ++opSeq;
        pendingActions = null; pendingChatId = null; running = true; stage = "Codespaces calisiyor\u2026";
        host.csAcquireWake(); host.csUiChanged(); host.csUpdateStatus();
        final CsClient.Runner r = new CsClient.Runner(CsConfig.localRoot(ctx), cfg); activeRunner = r;
        r.run(acts, new CsClient.ExecCb() {
            @Override public void onProgress(int sec, String lbl) { if (seq == opSeq && activeRunner == r && (sec == 0 || sec % 2 == 0)) { stage = sec > 0 ? "Codespaces (" + sec + " sn): " + lbl : "Codespaces: " + lbl; host.csUpdateStatus(); } }
            @Override public void onDone(List<CsProtocol.ExecResult> res) {
                if (seq != opSeq) return;
                running = false; activeRunner = null; stage = "";
                List<File> attachFiles = new ArrayList<>();
                for (CsProtocol.ExecResult er : res) { if (er.cwd != null && !er.cwd.isEmpty()) curCwd = er.cwd; if (er.undoCount >= 0) canUndo = er.undoCount > 0; if (er.ok && er.action.op == CsProtocol.Op.ATTACH && !er.files.isEmpty()) attachFiles.addAll(er.files); }
                host.csUiChanged();
                if (cb != null) cb.done(res); else host.csUiExecDone(res, sendBack);
                int ok = 0; for (CsProtocol.ExecResult er : res) if (er.ok) ok++;
                if (sendBack && mode && tc.equals(host.csChatId())) {
                    if (countTurn) autoTurns++; else autoTurns = 0;
                    sendFeedbackWhenFree(tc, CsProtocol.formatFeedback(res), "\ud83d\udda5\ufe0f " + ok + "/" + res.size() + " islem -> modele iletildi", attachFiles, 0);
                } else { if (!host.csIsGenerating()) host.csReleaseWake(); host.csUpdateStatus(); }
            }
        });
    }
    /** Model hala yaziyorsa geri bildirimi dusurmez: Tam Otonom'da 2 sn arayla 40 kez, digerlerinde 3 kez dener. */
    private void sendFeedbackWhenFree(final String tc, final String text, final String shown, final List<File> files, final int attempt) {
        if (!mode || !tc.equals(host.csChatId())) { if (!host.csIsGenerating()) host.csReleaseWake(); host.csUpdateStatus(); return; }
        if (!host.csIsGenerating()) { host.csSendFollowup(text, shown, files); return; }
        int max = cfg.getMode() == CsConfig.MODE_FULL ? 40 : 3;
        if (attempt >= max) { host.csToast("Model mesgul: sonuc gonderilemedi, tekrar dene"); host.csReleaseWake(); host.csUpdateStatus(); return; }
        h.postDelayed(() -> sendFeedbackWhenFree(tc, text, shown, files, attempt + 1), 2000);
    }
    public void runUndo() { if (running) { host.csToast("Komut calisirken geri alinamaz"); return; } CsClient.fsUndo(cfg, (ok, msg, cwd, undo) -> { if (cwd != null && !cwd.isEmpty()) curCwd = cwd; if (undo >= 0) canUndo = undo > 0; host.csUiChanged(); host.csUpdateStatus(); host.csToast(msg); }); }
    public void stopRunning() { if (!running || activeRunner == null) return; stage = "Durduruluyor\u2026"; host.csUpdateStatus(); activeRunner.cancel(); }
    public void clearPending() { pendingActions = null; pendingChatId = null; host.csUpdateStatus(); }
}
