package com.raphael.app.codespaces;
import android.app.Dialog;
import android.content.*;
import android.graphics.Typeface;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import com.raphael.app.code.CodeUi;
import com.raphael.app.ui.Ui;
import java.util.*;
public class CsMachinesUi {
    private static LinearLayout.LayoutParams lpTop(int dp) { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2); l.topMargin = Ui.dp(dp); return l; }
    private static EditText inp(Context c, String hint, String val, boolean multi) {
        EditText e = new EditText(c); e.setHint(hint); e.setText(val); e.setTextSize(Ui.sp(12.5f)); e.setTextColor(Ui.TEXT); e.setHintTextColor(Ui.MUTED);
        e.setBackground(Ui.round(Ui.SURFACE, 10, Ui.BORDER, 1)); e.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
        if (multi) e.setMaxLines(3); else e.setSingleLine(true); return e;
    }
    private static int colorFor(int st) { return st == CsGhApi.ST_READY ? Ui.GREEN : st == CsGhApi.ST_VM_UP ? Ui.AMBER : (st == CsGhApi.ST_OFF || st == CsGhApi.ST_CLOSING) ? Ui.RED : Ui.MUTED; }
    private static int csStateColor(String st) {
        if ("Available".equalsIgnoreCase(st)) return Ui.AMBER;
        if ("Shutdown".equalsIgnoreCase(st) || "Stopped".equalsIgnoreCase(st) || "ShuttingDown".equalsIgnoreCase(st) || "Stopping".equalsIgnoreCase(st)) return Ui.RED;
        return Ui.MUTED;
    }
    private static TextView tabPill(Context c, String txt, View.OnClickListener l) {
        TextView t = Ui.text(c, txt, 11.5f, Ui.MUTED); t.setGravity(Gravity.CENTER); t.setTypeface(Typeface.DEFAULT, Typeface.BOLD); t.setOnClickListener(l); return t;
    }
    private static void setTabSel(TextView a, TextView b, boolean first) {
        a.setTextColor(first ? 0xFFFFFFFF : Ui.MUTED); a.setBackground(Ui.ripple(first ? Ui.round(Ui.TEXT, 12, 0, 0) : null));
        b.setTextColor(!first ? 0xFFFFFFFF : Ui.MUTED); b.setBackground(Ui.ripple(!first ? Ui.round(Ui.ACCENT, 12, 0, 0) : null));
    }

    public static void showMachinesDialog(final Context c, final CsManager mgr, final String pendingTask, final Runnable onSync) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        LinearLayout hdr = new LinearLayout(c); hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView tt = Ui.text(c, "Codespaces", 16.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD);
        hdr.addView(tt, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView refBtn = Ui.pill(c, "Yenile", 11, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        hdr.addView(refBtn, new LinearLayout.LayoutParams(-2, -2)); box.addView(hdr);

        LinearLayout seg = new LinearLayout(c); seg.setBackground(Ui.round(Ui.BUBBLE, 14, Ui.BORDER, 1)); seg.setPadding(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
        final TextView tMac = tabPill(c, "Makineler", null), tRep = tabPill(c, "Repolar", null);
        seg.addView(tMac, new LinearLayout.LayoutParams(0, Ui.dp(28), 1f));
        seg.addView(tRep, new LinearLayout.LayoutParams(0, Ui.dp(28), 1f));
        box.addView(seg, lpTop(8));

        final TextView subTv = Ui.text(c, "Kontrol ediliyor...", 11.5f, Ui.MUTED); box.addView(subTv, lpTop(6));
        final LinearLayout macWrap = new LinearLayout(c); macWrap.setOrientation(LinearLayout.VERTICAL);
        ScrollView svM = CodeUi.maxScroll(c, 260); final LinearLayout listM = new LinearLayout(c); listM.setOrientation(LinearLayout.VERTICAL); svM.addView(listM, new ViewGroup.LayoutParams(-1, -2));
        macWrap.addView(svM);
        LinearLayout botM = new LinearLayout(c);
        TextView addM = Ui.pill(c, "+ Makine Ekle", 12, 0xFFFFFFFF, Ui.TEXT, 0);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, Ui.dp(38), 1f); l1.rightMargin = Ui.dp(6); botM.addView(addM, l1);
        final TextView patBtn = Ui.pill(c, "GitHub Hesaplari (" + mgr.cfg.profiles.accounts().size() + ")", 12, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        botM.addView(patBtn, new LinearLayout.LayoutParams(0, Ui.dp(38), 1f));
        macWrap.addView(botM, lpTop(10));
        box.addView(macWrap, lpTop(6));

        final LinearLayout repWrap = new LinearLayout(c); repWrap.setOrientation(LinearLayout.VERTICAL); repWrap.setVisibility(View.GONE);
        box.addView(repWrap, lpTop(6));

        TextView cls = Ui.pill(c, "Kapat", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); cls.setOnClickListener(v -> d.dismiss());
        box.addView(cls, lpTop(8));

        final Handler h = new Handler(Looper.getMainLooper());
        final int[] gen = {0}; final boolean[] alive = {true};
        final int[] curTab = {0};
        final Runnable[] refreshM = new Runnable[1];
        final Runnable[] refreshR = new Runnable[1];
        final Runnable autoRef = () -> { if (alive[0] && d.isShowing() && curTab[0] == 0 && refreshM[0] != null) refreshM[0].run(); };
        d.setOnDismissListener(di -> { alive[0] = false; h.removeCallbacks(autoRef); });

        final Map<String, CsGhApi.RemoteCs> remoteMap = new LinkedHashMap<>();
        final Map<String, List<CsGhApi.RemoteCs>> repoCsMap = new HashMap<>();
        final Map<String, String> gistUrls = new HashMap<>();

        final Runnable closeAll = () -> { if (d.isShowing()) d.dismiss(); if (onSync != null) onSync.run(); };
        final ReposController rcHolder = new ReposController(c, d, mgr, null, pendingTask, closeAll, () -> { if (refreshM[0] != null) refreshM[0].run(); }, alive, repoCsMap, gistUrls, subTv);
        rcHolder.buildInto(repWrap);
        refreshR[0] = rcHolder::load;

        refreshM[0] = () -> {
            h.removeCallbacks(autoRef); final int g = ++gen[0]; listM.removeAllViews(); remoteMap.clear(); repoCsMap.clear(); gistUrls.clear();
            final List<CsProfiles.Account> accs = mgr.cfg.profiles.accounts();
            final List<CsProfiles.Machine> macs = mgr.cfg.profiles.machines();
            if (curTab[0] == 0) subTv.setText(accs.size() + " PAT · " + macs.size() + " makine · test ediliyor...");
            final int[] remAcc = {accs.size()};
            Runnable afterAcc = () -> {
                if (!alive[0] || g != gen[0]) return;
                listM.removeAllViews(); Set<String> shownCs = new HashSet<>(); boolean hasTrans = false;
                for (final CsProfiles.Machine m : macs) {
                    CsGhApi.RemoteCs rc = !m.csName.isEmpty() ? remoteMap.get(m.csName) : null;
                    if (rc != null) shownCs.add(m.csName);
                    final String knownVm = rc != null ? rc.state : "";
                    if ("ShuttingDown".equalsIgnoreCase(knownVm) || "Stopping".equalsIgnoreCase(knownVm) || "Starting".equalsIgnoreCase(knownVm) || "Creating".equalsIgnoreCase(knownVm)) hasTrans = true;
                    if (rc != null && m.repo.isEmpty() && !rc.repo.isEmpty()) m.repo = rc.repo;
                    addMachineRow(c, d, mgr, m, knownVm, gistUrls.get(m.csName), pendingTask, refreshM[0], onSync, listM, g, gen, alive);
                }
                for (final CsGhApi.RemoteCs rc : remoteMap.values()) {
                    if (!shownCs.contains(rc.name)) {
                        if ("ShuttingDown".equalsIgnoreCase(rc.state) || "Stopping".equalsIgnoreCase(rc.state) || "Starting".equalsIgnoreCase(rc.state) || "Creating".equalsIgnoreCase(rc.state)) hasTrans = true;
                        addUnregisteredRow(c, d, mgr, rc, gistUrls.get(rc.name), pendingTask, refreshM[0], onSync, listM, g, gen, alive);
                    }
                }
                if (curTab[0] == 0) {
                    if (macs.isEmpty() && remoteMap.isEmpty()) {
                        listM.addView(Ui.text(c, "Kayitli makine veya PAT bulunamadi. Asagidan makine veya GitHub PAT ekleyin.", 12, Ui.MUTED));
                        subTv.setText("Baslamak icin PAT veya makine ekleyin");
                    } else subTv.setText(accs.size() + " PAT · Secmek veya kurmak icin dokun");
                }
                if (rcHolder.loaded && curTab[0] == 1) rcHolder.renderList();
                if (hasTrans) h.postDelayed(autoRef, 5000);
            };
            if (accs.isEmpty()) { afterAcc.run(); return; }
            for (final CsProfiles.Account a : accs) {
                CsGhApi.listCodespaces(a.pat, a.id, a.login, (ok, csList, msg) -> {
                    if (!alive[0] || g != gen[0]) return;
                    if (ok && csList != null) for (CsGhApi.RemoteCs rc : csList) {
                        if (!remoteMap.containsKey(rc.name)) remoteMap.put(rc.name, rc);
                        if (!rc.repo.isEmpty()) repoCsMap.computeIfAbsent(rc.repo.toLowerCase(Locale.US), k -> new ArrayList<>()).add(rc);
                    }
                    if (!a.gistId.isEmpty()) {
                        CsGhApi.readTunnelMap(a.pat, a.gistId, (mok, mp, mmsg) -> {
                            if (!alive[0] || g != gen[0]) return;
                            for (Map.Entry<String, CsGhApi.TunnelInfo> en : mp.entrySet()) gistUrls.put(en.getKey(), en.getValue().url);
                            if (--remAcc[0] <= 0) afterAcc.run();
                        });
                    } else if (--remAcc[0] <= 0) afterAcc.run();
                });
            }
        };

        View.OnClickListener switchMac = v -> { curTab[0] = 0; setTabSel(tMac, tRep, true); macWrap.setVisibility(View.VISIBLE); repWrap.setVisibility(View.GONE); refreshM[0].run(); };
        View.OnClickListener switchRep = v -> { curTab[0] = 1; setTabSel(tMac, tRep, false); macWrap.setVisibility(View.GONE); repWrap.setVisibility(View.VISIBLE); if (!rcHolder.loaded) rcHolder.load(); else rcHolder.renderList(); };
        tMac.setOnClickListener(switchMac); tRep.setOnClickListener(switchRep);
        setTabSel(tMac, tRep, true);

        refBtn.setOnClickListener(v -> { if (curTab[0] == 0) refreshM[0].run(); else { refreshM[0].run(); rcHolder.load(); } });
        addM.setOnClickListener(v -> showEditMachineDialog(c, mgr, null, refreshM[0]));
        patBtn.setOnClickListener(v -> showAccountsDialog(c, mgr, pendingTask, closeAll, () -> { patBtn.setText("GitHub Hesaplari (" + mgr.cfg.profiles.accounts().size() + ")"); rcHolder.syncAccount(); refreshM[0].run(); }));
        d.show(); refreshM[0].run();
    }

    // ---- Hesaba bagli repolar ayri pencere (GitHub Hesaplari ekranindan acilir)
    public static void showAccountReposDialog(final Context c, final CsManager mgr, final CsProfiles.Account acc, final String pendingTask, final Runnable onSync, final Runnable onRefreshParent) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        LinearLayout hdr = new LinearLayout(c); hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView tt = Ui.text(c, acc.display() + " · Repolar", 15.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); tt.setSingleLine(true); tt.setEllipsize(TextUtils.TruncateAt.END);
        hdr.addView(tt, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView refBtn = Ui.pill(c, "Yenile", 11, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        hdr.addView(refBtn, new LinearLayout.LayoutParams(-2, -2)); box.addView(hdr);
        final TextView subTv = Ui.text(c, "Repolar ve Codespace durumlari yukleniyor...", 11.5f, Ui.MUTED); box.addView(subTv, lpTop(6));
        final LinearLayout repWrap = new LinearLayout(c); repWrap.setOrientation(LinearLayout.VERTICAL); box.addView(repWrap, lpTop(6));
        TextView cls = Ui.pill(c, "Kapat", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); cls.setOnClickListener(v -> d.dismiss()); box.addView(cls, lpTop(8));
        final boolean[] alive = {true}; d.setOnDismissListener(di -> alive[0] = false);
        final Map<String, List<CsGhApi.RemoteCs>> repoCsMap = new HashMap<>();
        final Map<String, String> gistUrls = new HashMap<>();
        final Runnable closeAcc = () -> { if (d.isShowing()) d.dismiss(); if (onSync != null) onSync.run(); };
        final ReposController rc = new ReposController(c, d, mgr, acc, pendingTask, closeAcc, onRefreshParent, alive, repoCsMap, gistUrls, subTv);
        rc.buildInto(repWrap);
        refBtn.setOnClickListener(v -> rc.load());
        d.show(); rc.load();
    }

    private static class ReposController {
        final Context c; final Dialog parentD; final CsManager mgr; final String pendingTask; final Runnable onSync, onParent;
        final boolean[] alive; final Map<String, List<CsGhApi.RemoteCs>> repoCsMap; final Map<String, String> gistUrls; final TextView subTv;
        CsProfiles.Account fixedAcc, selAcc;
        EditText edSearch; TextView accBtn, moreBtn; LinearLayout list;
        final List<CsGhApi.RepoInfo> repos = new ArrayList<>();
        int page = 1; boolean hasMore = false, loaded = false; String query = "";
        ReposController(Context c, Dialog pd, CsManager m, CsProfiles.Account fa, String pt, Runnable os, Runnable op, boolean[] al, Map<String, List<CsGhApi.RemoteCs>> rcm, Map<String, String> gu, TextView st) {
            this.c=c; this.parentD=pd; this.mgr=m; this.fixedAcc=fa; this.selAcc=fa; this.pendingTask=pt; this.onSync=os; this.onParent=op; this.alive=al; this.repoCsMap=rcm; this.gistUrls=gu; this.subTv=st; syncAccount();
        }
        void syncAccount() {
            if (fixedAcc != null) { selAcc = fixedAcc; return; }
            List<CsProfiles.Account> accs = mgr.cfg.profiles.accounts();
            if (selAcc != null) { CsProfiles.Account f = mgr.cfg.profiles.findAccount(selAcc.id); if (f != null) { selAcc = f; return; } }
            selAcc = accs.isEmpty() ? null : accs.get(0);
            if (accBtn != null) updAccBtn();
        }
        void updAccBtn() {
            if (accBtn == null) return;
            List<CsProfiles.Account> accs = mgr.cfg.profiles.accounts();
            accBtn.setVisibility(fixedAcc == null && accs.size() > 1 ? View.VISIBLE : View.GONE);
            accBtn.setText(selAcc == null ? "PAT Yok" : selAcc.display() + "  \u25be");
        }
        void buildInto(LinearLayout root) {
            LinearLayout topRow = new LinearLayout(c); topRow.setGravity(Gravity.CENTER_VERTICAL);
            edSearch = inp(c, "Repo ara...", "", false);
            edSearch.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int k) {}
                public void onTextChanged(CharSequence s, int a, int b, int k) {}
                public void afterTextChanged(Editable e) { query = e.toString().trim().toLowerCase(Locale.US); renderList(); }
            });
            topRow.addView(edSearch, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView newB = Ui.pill(c, "+ Yeni Repo", 11.5f, 0xFFFFFFFF, Ui.ACCENT, 0);
            newB.setOnClickListener(v -> {
                syncAccount();
                if (selAcc == null) { Toast.makeText(c, "Once GitHub PAT hesabi ekleyin", Toast.LENGTH_SHORT).show(); return; }
                final CsProfiles.Account capAcc = selAcc;
                showCreateRepoDialog(c, mgr, capAcc, pendingTask, () -> load(), (repo) -> {
                    parentD.dismiss();
                    showCreateCodespaceDialog(c, mgr, capAcc, repo, null, pendingTask, onSync);
                });
            });
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2); nl.leftMargin = Ui.dp(6); topRow.addView(newB, nl);
            root.addView(topRow);
            accBtn = Ui.pill(c, "", 11.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
            accBtn.setOnClickListener(v -> {
                final List<CsProfiles.Account> accs = mgr.cfg.profiles.accounts(); if (accs.isEmpty()) return;
                LinearLayout b2 = CodeUi.dialogBox(c); final Dialog d2 = CodeUi.themedDialog(c, b2);
                b2.addView(Ui.text(c, "Hesap Sec", 15, Ui.TEXT));
                for (final CsProfiles.Account a : accs) {
                    TextView row = Ui.pill(c, a.display(), 12.5f, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
                    row.setOnClickListener(v2 -> { selAcc = a; updAccBtn(); d2.dismiss(); load(); }); b2.addView(row, lpTop(6));
                }
                d2.show();
            });
            root.addView(accBtn, lpTop(6)); updAccBtn();
            ScrollView sv = CodeUi.maxScroll(c, 260); list = new LinearLayout(c); list.setOrientation(LinearLayout.VERTICAL); sv.addView(list, new ViewGroup.LayoutParams(-1, -2));
            root.addView(sv, lpTop(8));
            moreBtn = Ui.pill(c, "Daha fazla repo yukle...", 11.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
            moreBtn.setVisibility(View.GONE); moreBtn.setOnClickListener(v -> loadMore());
            root.addView(moreBtn, lpTop(6));
        }
        void load() {
            syncAccount(); repos.clear(); page = 1; hasMore = false; loaded = false; list.removeAllViews();
            if (selAcc == null) { subTv.setText("Once GitHub PAT hesabi ekleyin"); list.addView(Ui.text(c, "Repolari gormek icin GitHub PAT ekleyin.", 12, Ui.MUTED)); return; }
            subTv.setText(selAcc.display() + " repolari yukleniyor...");
            final boolean[] got = {false, false};
            CsGhApi.listCodespaces(selAcc.pat, selAcc.id, selAcc.login, (ok, csList, msg) -> {
                if (!alive[0]) return;
                if (ok && csList != null) {
                    repoCsMap.clear();
                    for (CsGhApi.RemoteCs rc : csList) if (!rc.repo.isEmpty()) repoCsMap.computeIfAbsent(rc.repo.toLowerCase(Locale.US), k -> new ArrayList<>()).add(rc);
                }
                if (!selAcc.gistId.isEmpty()) {
                    CsGhApi.readTunnelMap(selAcc.pat, selAcc.gistId, (mok, mp, mmsg) -> {
                        if (!alive[0]) return;
                        for (Map.Entry<String, CsGhApi.TunnelInfo> en : mp.entrySet()) gistUrls.put(en.getKey(), en.getValue().url);
                        got[0] = true; if (got[1]) renderList();
                    });
                } else { got[0] = true; if (got[1]) renderList(); }
            });
            CsGhApi.listRepos(selAcc.pat, 1, (ok, rList, more, msg) -> {
                if (!alive[0]) return;
                loaded = true; got[1] = true;
                if (!ok) { subTv.setText("Hata: " + msg); list.removeAllViews(); list.addView(Ui.text(c, msg, 12, Ui.RED)); return; }
                repos.addAll(rList); hasMore = more; renderList();
            });
        }
        void loadMore() {
            if (selAcc == null || !hasMore) return;
            moreBtn.setEnabled(false); moreBtn.setText("Yukleniyor...");
            CsGhApi.listRepos(selAcc.pat, ++page, (ok, rList, more, msg) -> {
                if (!alive[0]) return;
                moreBtn.setEnabled(true); moreBtn.setText("Daha fazla repo yukle...");
                if (ok && rList != null) { repos.addAll(rList); hasMore = more; renderList(); }
                else Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
            });
        }
        void renderList() {
            if (list == null || selAcc == null) return;
            list.removeAllViews(); int shown = 0;
            for (final CsGhApi.RepoInfo rp : repos) {
                if (!query.isEmpty() && !rp.fullName.toLowerCase(Locale.US).contains(query) && !rp.description.toLowerCase(Locale.US).contains(query)) continue;
                shown++;
                final List<CsGhApi.RemoteCs> css = repoCsMap.get(rp.fullName.toLowerCase(Locale.US));
                LinearLayout row = new LinearLayout(c); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
                row.setBackground(Ui.ripple(Ui.round(Ui.SURFACE, 12, Ui.BORDER, 1)));
                View dot = new View(c);
                int dotCol = (css != null && !css.isEmpty()) ? csStateColor(css.get(0).state) : Ui.MUTED;
                dot.setBackground(Ui.round(dotCol, 5, 0, 0));
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(10), Ui.dp(10)); dl.rightMargin = Ui.dp(10); row.addView(dot, dl);
                LinearLayout mid = new LinearLayout(c); mid.setOrientation(LinearLayout.VERTICAL);
                String visTag = rp.isPrivate ? " [Private]" : " [Public]";
                String langTag = rp.language.isEmpty() ? "" : " · " + rp.language;
                TextView t1 = Ui.text(c, rp.name + visTag + langTag, 13f, Ui.TEXT); t1.setSingleLine(true); t1.setEllipsize(TextUtils.TruncateAt.END); mid.addView(t1);
                String csInfo;
                if (css != null && !css.isEmpty()) {
                    CsGhApi.RemoteCs f = css.get(0);
                    String nm = f.displayName.isEmpty() ? f.name : f.displayName;
                    csInfo = "Codespace var (" + css.size() + "): " + nm + " · " + f.state;
                } else csInfo = "Codespace yok · Olusturmak icin dokun";
                TextView t2 = Ui.text(c, csInfo, 11f, (css != null && !css.isEmpty()) ? Ui.TEXT : Ui.MUTED); t2.setSingleLine(true); t2.setEllipsize(TextUtils.TruncateAt.END);
                mid.addView(t2, lpTop(2));
                row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
                row.setOnClickListener(v -> {
                    if (css != null && !css.isEmpty()) showRepoCodespacesDialog(c, parentD, mgr, selAcc, rp, css, gistUrls, pendingTask, () -> { load(); if (onParent != null) onParent.run(); }, onSync);
                    else { parentD.dismiss(); showCreateCodespaceDialog(c, mgr, selAcc, rp, null, pendingTask, onSync); }
                });
                row.setOnLongClickListener(v -> { showDeleteRepoConfirm(c, mgr, selAcc, rp, css, () -> { load(); if (onParent != null) onParent.run(); }); return true; });
                list.addView(row, lpTop(6));
            }
            moreBtn.setVisibility(hasMore ? View.VISIBLE : View.GONE);
            subTv.setText(selAcc.display() + " · " + shown + " repo" + (repos.size() > shown ? " (filtre)" : ""));
            if (shown == 0) list.addView(Ui.text(c, repos.isEmpty() ? "Hic repo bulunamadi." : "Aramaya uyan repo yok.", 12, Ui.MUTED));
        }
    }

    private static void showRepoCodespacesDialog(final Context c, final Dialog parentD, final CsManager mgr, final CsProfiles.Account acc, final CsGhApi.RepoInfo rp, final List<CsGhApi.RemoteCs> css, final Map<String, String> gistUrls, final String pendingTask, final Runnable refreshRepos, final Runnable onSync) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, rp.fullName, 16, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        box.addView(Ui.text(c, css.size() + " Codespace bulundu · yonetmek icin dokun", 11.5f, Ui.MUTED), lpTop(4));
        ScrollView sv = CodeUi.maxScroll(c, 220); LinearLayout list = new LinearLayout(c); list.setOrientation(LinearLayout.VERTICAL); sv.addView(list, new ViewGroup.LayoutParams(-1, -2));
        box.addView(sv, lpTop(10));
        final boolean[] alive = {true}; d.setOnDismissListener(di -> alive[0] = false);
        for (final CsGhApi.RemoteCs rc : css) {
            CsProfiles.Machine existing = mgr.cfg.profiles.findByCsName(rc.name);
            final CsProfiles.Machine m = existing != null ? existing : new CsProfiles.Machine();
            if (existing == null) { m.label = rc.displayName.isEmpty() ? rp.name : rc.displayName; m.csName = rc.name; m.repo = rp.fullName; m.accountId = acc.id; m.url = CsProfiles.defUrl(rc.name); }
            LinearLayout row = new LinearLayout(c); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
            row.setBackground(Ui.ripple(Ui.round(Ui.SURFACE, 12, Ui.BORDER, 1)));
            final View dot = new View(c); dot.setBackground(Ui.round(csStateColor(rc.state), 5, 0, 0));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(10), Ui.dp(10)); dl.rightMargin = Ui.dp(10); row.addView(dot, dl);
            LinearLayout mid = new LinearLayout(c); mid.setOrientation(LinearLayout.VERTICAL);
            mid.addView(Ui.text(c, m.display() + (rc.machineDesc.isEmpty() ? "" : " · " + rc.machineDesc), 12.5f, Ui.TEXT));
            final TextView sub = Ui.text(c, rc.state + " · sunucu test ediliyor...", 11f, Ui.MUTED);
            sub.setSingleLine(true); sub.setEllipsize(TextUtils.TruncateAt.END); mid.addView(sub, lpTop(2));
            row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
            final CsGhApi.MachineStatus[] stH = {new CsGhApi.MachineStatus()};
            stH[0].vmState = rc.state;
            stH[0].st = "Shutdown".equalsIgnoreCase(rc.state) || "Stopped".equalsIgnoreCase(rc.state) ? CsGhApi.ST_OFF : "Available".equalsIgnoreCase(rc.state) ? CsGhApi.ST_VM_UP : CsGhApi.ST_UNKNOWN;
            stH[0].noServer = m.token.isEmpty();
            row.setOnClickListener(v -> { d.dismiss(); showMachineConfirm(c, parentD, mgr, m, acc, rp, stH[0], pendingTask, refreshRepos, onSync); });
            list.addView(row, lpTop(6));
            String derived = acc.deriveToken(m.csName);
            CsGhApi.probeMachine(m, rc.state, gistUrls.get(rc.name), acc.pat, derived, ms -> {
                if (!alive[0]) return;
                stH[0] = ms; dot.setBackground(Ui.round(colorFor(ms.st), 5, 0, 0)); sub.setText(ms.detail);
            });
        }
        TextView newCs = Ui.pill(c, "+ Bu Repoda Yeni Codespace Olustur", 12.5f, 0xFFFFFFFF, Ui.TEXT, 0);
        newCs.setOnClickListener(v -> { d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss(); showCreateCodespaceDialog(c, mgr, acc, rp, css, pendingTask, onSync); });
        box.addView(newCs, lpTop(12));
        TextView cls = Ui.pill(c, "Geri", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); cls.setOnClickListener(v -> d.dismiss());
        box.addView(cls, lpTop(6)); d.show();
    }

    private static void showCreateRepoDialog(final Context c, final CsManager mgr, final CsProfiles.Account acc, final String pendingTask, final Runnable onCreatedOnly, final RepoCallback onStartNew) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, "Yeni Repo Olustur", 16.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        box.addView(Ui.text(c, "Hesap: " + acc.display(), 11.5f, Ui.MUTED), lpTop(3));
        final EditText edName = inp(c, "Repo adi (orn: raphael-code)", "", false);
        final EditText edDesc = inp(c, "Aciklama (istege bagli)", "", false);
        box.addView(edName, lpTop(10)); box.addView(edDesc, lpTop(6));
        final boolean[] isPriv = {true}; final boolean[] autoDev = {true};
        LinearLayout visRow = new LinearLayout(c);
        final TextView pPriv = Ui.pill(c, "Private (Gizli)", 12, 0xFFFFFFFF, Ui.TEXT, 0);
        final TextView pPub = Ui.pill(c, "Public (Acik)", 12, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
        Runnable updVis = () -> {
            pPriv.setTextColor(isPriv[0] ? 0xFFFFFFFF : Ui.TEXT); pPriv.setBackground(Ui.ripple(Ui.round(isPriv[0] ? Ui.TEXT : Ui.SURFACE, 14, isPriv[0] ? 0 : Ui.BORDER, isPriv[0] ? 0 : 1)));
            pPub.setTextColor(!isPriv[0] ? 0xFFFFFFFF : Ui.TEXT); pPub.setBackground(Ui.ripple(Ui.round(!isPriv[0] ? Ui.ACCENT : Ui.SURFACE, 14, !isPriv[0] ? 0 : Ui.BORDER, !isPriv[0] ? 0 : 1)));
        };
        pPriv.setOnClickListener(v -> { isPriv[0] = true; updVis.run(); }); pPub.setOnClickListener(v -> { isPriv[0] = false; updVis.run(); });
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(0, Ui.dp(36), 1f); vl.rightMargin = Ui.dp(6);
        visRow.addView(pPriv, vl); visRow.addView(pPub, new LinearLayout.LayoutParams(0, Ui.dp(36), 1f));
        box.addView(visRow, lpTop(8));
        final TextView devBtn = Ui.pill(c, "", 11.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        Runnable updDev = () -> devBtn.setText("Oto .devcontainer (sunucu): " + (autoDev[0] ? "Acik" : "Kapali"));
        updDev.run(); devBtn.setOnClickListener(v -> { autoDev[0] = !autoDev[0]; updDev.run(); });
        box.addView(devBtn, lpTop(8));
        final TextView stTv = Ui.text(c, "", 11.5f, Ui.MUTED); box.addView(stTv, lpTop(6));
        final TextView bGo = Ui.pill(c, "Olustur ve Codespace Baslat", 13, 0xFFFFFFFF, Ui.TEXT, 0);
        final TextView bOnly = Ui.pill(c, "Sadece Repo Olustur", 12.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        View.OnClickListener runCreate = v -> {
            final boolean andStart = v == bGo;
            String nm = edName.getText().toString().trim().replaceAll("\\s+", "-");
            if (nm.isEmpty()) { Toast.makeText(c, "Repo adi girin", Toast.LENGTH_SHORT).show(); return; }
            bGo.setEnabled(false); bOnly.setEnabled(false); stTv.setText("Repo olusturuluyor..."); stTv.setTextColor(Ui.AMBER);
            CsGhApi.createRepo(acc.pat, nm, edDesc.getText().toString().trim(), isPriv[0], true, (ok, rp, msg) -> {
                if (!ok || rp == null) { bGo.setEnabled(true); bOnly.setEnabled(true); stTv.setText(msg); stTv.setTextColor(Ui.RED); return; }
                Runnable fin = () -> {
                    d.dismiss();
                    if (andStart && onStartNew != null) onStartNew.onRepo(rp);
                    else { Toast.makeText(c, "Repo olusturuldu: " + rp.fullName, Toast.LENGTH_SHORT).show(); if (onCreatedOnly != null) onCreatedOnly.run(); }
                };
                if (autoDev[0] && !andStart) {
                    stTv.setText(".devcontainer ekleniyor...");
                    CsGhApi.commitDevcontainer(acc.pat, rp.owner, rp.name, rp.defaultBranch, false, ".devcontainer/devcontainer.json", (dok, dmsg) -> fin.run());
                } else fin.run();
            });
        };
        bGo.setOnClickListener(runCreate); bOnly.setOnClickListener(runCreate);
        box.addView(bGo, lpTop(10)); box.addView(bOnly, lpTop(6));
        TextView no = Ui.pill(c, "Iptal", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); no.setOnClickListener(v -> d.dismiss()); box.addView(no, lpTop(6)); d.show();
    }
    private static void showDeleteRepoConfirm(final Context c, final CsManager mgr, final CsProfiles.Account acc, final CsGhApi.RepoInfo rp, final List<CsGhApi.RemoteCs> css, final Runnable onDone) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, "Repoyu Sil", 16.5f, Ui.RED); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        box.addView(Ui.text(c, rp.fullName + (rp.isPrivate ? " [Private]" : " [Public]"), 12, Ui.ACCENT), lpTop(3));
        int csN = css == null ? 0 : css.size();
        box.addView(Ui.text(c, "Bu islem GERI ALINAMAZ. " + (csN > 0 ? ("Repoya bagli " + csN + " Codespace once silinecek. ") : "") + "Onaylamak icin repo adini yazin:", 11.5f, Ui.MUTED), lpTop(6));
        final EditText ed = inp(c, "Onay: " + rp.name, "", false);
        box.addView(ed, lpTop(8));
        final TextView stTv = Ui.text(c, "", 11.5f, Ui.MUTED); box.addView(stTv, lpTop(6));
        final TextView bDel = Ui.pill(c, "Repoyu Sil", 13, 0xFFFFFFFF, Ui.RED, 0);
        bDel.setEnabled(false); bDel.setAlpha(0.5f);
        ed.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int k) {}
            public void onTextChanged(CharSequence s, int a, int b, int k) {}
            public void afterTextChanged(Editable e) { boolean ok = e.toString().trim().equals(rp.name); bDel.setEnabled(ok); bDel.setAlpha(ok ? 1f : 0.5f); }
        });
        final Runnable doDelete = () -> {
            bDel.setEnabled(false); ed.setEnabled(false);
            final List<CsGhApi.RemoteCs> list = css == null ? new ArrayList<>() : new ArrayList<>(css);
            final int[] idx = {0};
            Runnable next = new Runnable() { public void run() {
                if (idx[0] >= list.size()) {
                    stTv.setText("Repo siliniyor..."); stTv.setTextColor(Ui.AMBER);
                    CsGhApi.deleteRepo(acc.pat, rp.owner, rp.name, (ok, s, msg) -> {
                        if (!ok) { stTv.setText(msg); stTv.setTextColor(Ui.RED); bDel.setEnabled(true); ed.setEnabled(true); return; }
                        d.dismiss(); Toast.makeText(c, "Silindi: " + rp.fullName, Toast.LENGTH_SHORT).show(); if (onDone != null) onDone.run();
                    });
                    return;
                }
                CsGhApi.RemoteCs rc = list.get(idx[0]++);
                stTv.setText("Codespace siliniyor (" + idx[0] + "/" + list.size() + "): " + rc.name); stTv.setTextColor(Ui.AMBER);
                CsGhApi.deleteCodespace(acc.pat, rc.name, (ok, s, msg) -> { CsProfiles.Machine em = mgr.cfg.profiles.findByCsName(rc.name); if (em != null) mgr.cfg.profiles.deleteMachine(em.id); run(); });
            }};
            next.run();
        };
        bDel.setOnClickListener(v -> doDelete.run());
        box.addView(bDel, lpTop(10));
        TextView no = Ui.pill(c, "Iptal", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); no.setOnClickListener(v -> d.dismiss()); box.addView(no, lpTop(6)); d.show();
    }
    private interface RepoCallback { void onRepo(CsGhApi.RepoInfo rp); }

    private static void showCreateCodespaceDialog(final Context c, final CsManager mgr, final CsProfiles.Account acc, final CsGhApi.RepoInfo repo, final List<CsGhApi.RemoteCs> existingCss, final String pendingTask, final Runnable onSync) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, "Yeni Codespace Olustur", 16.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        box.addView(Ui.text(c, repo.fullName + (repo.isPrivate ? " [Private]" : " [Public]"), 12, Ui.ACCENT), lpTop(3));
        final String[] selBranch = {repo.defaultBranch.isEmpty() ? "main" : repo.defaultBranch};
        final String[] selMachine = {""}; final String[] selMachineLbl = {"Varsayilan (en hafif)"};
        final List<String> branches = new ArrayList<>(); branches.add(selBranch[0]);
        final List<CsGhApi.MachineType> mTypes = new ArrayList<>();
        final CsGhApi.DevStatus[] devSt = {new CsGhApi.DevStatus()};
        final boolean[] withServer = {true}; final boolean[] useDevcontainer = {true};

        final TextView brBtn = Ui.pill(c, "Branch: " + selBranch[0] + "  \u25be", 12, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
        final TextView mtBtn = Ui.pill(c, "Makine: " + selMachineLbl[0] + "  \u25be", 12, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
        box.addView(brBtn, lpTop(10)); box.addView(mtBtn, lpTop(6));

        box.addView(Ui.text(c, "Kurulum secimi (nasil baslatilsin?):", 12, Ui.TEXT), lpTop(10));
        final TextView optSrv = Ui.pill(c, "Server kurulup baslatilsin ve baglansin", 12.5f, 0xFFFFFFFF, Ui.TEXT, 0);
        final TextView optOnly = Ui.pill(c, "Sadece Codespaces aktiflestirilsin (sunucusuz)", 12f, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
        final TextView devNote = Ui.text(c, "Devcontainer durumu kontrol ediliyor...", 11f, Ui.MUTED);
        final TextView devToggle = Ui.pill(c, "", 11f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);

        Runnable updMode = () -> {
            optSrv.setTextColor(withServer[0] ? 0xFFFFFFFF : Ui.TEXT);
            optSrv.setBackground(Ui.ripple(Ui.round(withServer[0] ? Ui.TEXT : Ui.SURFACE, 14, withServer[0] ? 0 : Ui.BORDER, withServer[0] ? 0 : 1)));
            optOnly.setTextColor(!withServer[0] ? 0xFFFFFFFF : Ui.TEXT);
            optOnly.setBackground(Ui.ripple(Ui.round(!withServer[0] ? Ui.ACCENT : Ui.SURFACE, 14, !withServer[0] ? 0 : Ui.BORDER, !withServer[0] ? 0 : 1)));
            if (!withServer[0]) {
                devNote.setText("Repoya hic dosya eklenmez; sadece GitHub VM acilir.");
                devToggle.setVisibility(View.GONE);
            } else if (devSt[0].hasRaphael) {
                devNote.setText("Repoda Raphael kurulumu (" + devSt[0].devPath + ") mevcut.");
                devToggle.setVisibility(View.GONE);
            } else {
                devToggle.setVisibility(View.VISIBLE);
                devToggle.setText(useDevcontainer[0] ? "Yontem: Repoya .devcontainer ekle (sifir tarayici)" : "Yontem: Dotfiles kullan (repoya dosya eklemeden)");
                devNote.setText(devSt[0].emptyRepo ? "Repo bos: ilk README + .devcontainer otomatik commit edilir." : useDevcontainer[0] ? "Repoya " + devSt[0].devPath + " eklenip otomatik kurulur." : "GitHub Settings > Dotfiles aciksa repoya dokunmadan kurulur.");
            }
        };
        optSrv.setOnClickListener(v -> { withServer[0] = true; updMode.run(); });
        optOnly.setOnClickListener(v -> { withServer[0] = false; updMode.run(); });
        devToggle.setOnClickListener(v -> { useDevcontainer[0] = !useDevcontainer[0]; updMode.run(); });
        box.addView(optSrv, lpTop(6)); box.addView(optOnly, lpTop(6)); box.addView(devToggle, lpTop(6)); box.addView(devNote, lpTop(6));
        updMode.run();

        final boolean[] alive = {true}; d.setOnDismissListener(di -> alive[0] = false);
        CsGhApi.checkDevcontainer(acc.pat, repo.owner, repo.name, selBranch[0], (ok, st, msg) -> {
            if (!alive[0] || !ok) return;
            devSt[0] = st;
            if (!st.branches.isEmpty()) { branches.clear(); branches.addAll(st.branches); if (!branches.contains(selBranch[0])) { selBranch[0] = branches.get(0); brBtn.setText("Branch: " + selBranch[0] + "  \u25be"); } }
            updMode.run();
        });
        CsGhApi.listRepoMachines(acc.pat, repo.owner, repo.name, selBranch[0], (ok, list, msg) -> {
            if (!alive[0] || !ok || list.isEmpty()) return;
            mTypes.clear(); mTypes.addAll(list);
            CsGhApi.MachineType first = list.get(0);
            selMachine[0] = first.name; selMachineLbl[0] = first.cpus + " core · " + first.memGb + " GB";
            mtBtn.setText("Makine: " + selMachineLbl[0] + "  \u25be");
        });
        brBtn.setOnClickListener(v -> {
            LinearLayout b2 = CodeUi.dialogBox(c); final Dialog d2 = CodeUi.themedDialog(c, b2);
            b2.addView(Ui.text(c, "Branch Sec", 15, Ui.TEXT));
            for (final String br : branches) {
                TextView row = Ui.pill(c, br, 12.5f, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
                row.setOnClickListener(v2 -> { selBranch[0] = br; brBtn.setText("Branch: " + br + "  \u25be"); d2.dismiss(); }); b2.addView(row, lpTop(6));
            } d2.show();
        });
        mtBtn.setOnClickListener(v -> {
            if (mTypes.isEmpty()) { Toast.makeText(c, "Makine listesi alinamadi, varsayilan kullanilacak", Toast.LENGTH_SHORT).show(); return; }
            LinearLayout b2 = CodeUi.dialogBox(c); final Dialog d2 = CodeUi.themedDialog(c, b2);
            b2.addView(Ui.text(c, "Makine Tipi Sec", 15, Ui.TEXT));
            for (final CsGhApi.MachineType mt : mTypes) {
                String lbl = mt.cpus + " core · " + mt.memGb + " GB RAM (" + mt.diskGb + " GB disk)";
                TextView row = Ui.pill(c, lbl, 12, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
                row.setOnClickListener(v2 -> { selMachine[0] = mt.name; selMachineLbl[0] = mt.cpus + " core · " + mt.memGb + " GB"; mtBtn.setText("Makine: " + selMachineLbl[0] + "  \u25be"); d2.dismiss(); });
                b2.addView(row, lpTop(6));
            } d2.show();
        });

        TextView go = Ui.pill(c, "Olustur ve Baslat", 13.5f, 0xFFFFFFFF, Ui.TEXT, 0);
        go.setOnClickListener(v -> {
            d.dismiss();
            boolean needCommit = withServer[0] && !devSt[0].hasRaphael && useDevcontainer[0];
            String useDevPath = !withServer[0] ? "" : (devSt[0].hasRaphael || needCommit) ? devSt[0].devPath : "";
            runCreateAction(c, mgr, acc, repo, selBranch[0], selMachine[0], withServer[0], needCommit, devSt[0].emptyRepo, useDevPath, pendingTask, onSync);
        });
        box.addView(go, lpTop(12));
        TextView no = Ui.pill(c, "Iptal", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); no.setOnClickListener(v -> d.dismiss()); box.addView(no, lpTop(6)); d.show();
    }

    private static void addMachineRow(final Context c, final Dialog parentD, final CsManager mgr, final CsProfiles.Machine m, final String knownVm, final String gistUrl, final String pendingTask, final Runnable refresh, final Runnable onSync, LinearLayout list, final int g, final int[] gen, final boolean[] alive) {
        LinearLayout row = new LinearLayout(c); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
        boolean act = mgr.mode && m.id.equals(mgr.cfg.profiles.activeId());
        row.setBackground(Ui.ripple(Ui.round(act ? Ui.BUBBLE : Ui.SURFACE, 12, act ? Ui.ACCENT : Ui.BORDER, 1)));
        final View dot = new View(c); dot.setBackground(Ui.round(Ui.MUTED, 5, 0, 0));
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(10), Ui.dp(10)); dl.rightMargin = Ui.dp(10); row.addView(dot, dl);
        LinearLayout mid = new LinearLayout(c); mid.setOrientation(LinearLayout.VERTICAL);
        mid.addView(Ui.text(c, m.display() + (act ? "  [Bagli]" : ""), 13f, Ui.TEXT));
        final TextView sub = Ui.text(c, (m.repo.isEmpty() ? m.url : m.repo) + " · test ediliyor...", 11f, Ui.MUTED);
        sub.setSingleLine(true); sub.setEllipsize(TextUtils.TruncateAt.END); mid.addView(sub, lpTop(2));
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView ed = Ui.pill(c, "Duzenle", 10.5f, Ui.MUTED, Ui.BUBBLE, 0);
        ed.setOnClickListener(v -> showEditMachineDialog(c, mgr, m, refresh)); row.addView(ed, new LinearLayout.LayoutParams(-2, -2));
        final CsGhApi.MachineStatus[] stHolder = {new CsGhApi.MachineStatus()};
        row.setOnClickListener(v -> showMachineConfirm(c, parentD, mgr, m, mgr.cfg.profiles.accountFor(m), null, stHolder[0], pendingTask, refresh, onSync));
        list.addView(row, lpTop(6));
        CsProfiles.Account acc = mgr.cfg.profiles.accountFor(m);
        String derived = (acc != null && !acc.bootSeed.isEmpty()) ? acc.deriveToken(m.csName) : "";
        CsGhApi.probeMachine(m, knownVm, gistUrl, acc == null ? "" : acc.pat, derived, ms -> {
            if (!alive[0] || g != gen[0]) return;
            stHolder[0] = ms; dot.setBackground(Ui.round(colorFor(ms.st), 5, 0, 0));
            String prefix = m.repo.isEmpty() ? "" : m.repo + " · ";
            sub.setText(prefix + ms.detail);
        });
    }
    private static void addUnregisteredRow(final Context c, final Dialog parentD, final CsManager mgr, final CsGhApi.RemoteCs rc, final String gistUrl, final String pendingTask, final Runnable refresh, final Runnable onSync, LinearLayout list, final int g, final int[] gen, final boolean[] alive) {
        LinearLayout row = new LinearLayout(c); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
        row.setBackground(Ui.ripple(Ui.round(Ui.CODEBG, 12, Ui.BORDER, 1)));
        final View dot = new View(c); dot.setBackground(Ui.round(csStateColor(rc.state), 5, 0, 0));
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(10), Ui.dp(10)); dl.rightMargin = Ui.dp(10); row.addView(dot, dl);
        LinearLayout mid = new LinearLayout(c); mid.setOrientation(LinearLayout.VERTICAL);
        String nm = rc.displayName.isEmpty() ? rc.name : rc.displayName;
        mid.addView(Ui.text(c, nm + "  [GitHub]", 13f, Ui.TEXT));
        String subTxt = rc.repo + " · " + rc.state + (rc.accountLogin.isEmpty() ? "" : " · @" + rc.accountLogin);
        final TextView sub = Ui.text(c, subTxt, 11f, Ui.MUTED); sub.setSingleLine(true); sub.setEllipsize(TextUtils.TruncateAt.END); mid.addView(sub, lpTop(2));
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        final CsProfiles.Machine m = new CsProfiles.Machine();
        m.label = nm; m.csName = rc.name; m.repo = rc.repo; m.accountId = rc.accountId; m.url = CsProfiles.defUrl(rc.name);
        final CsProfiles.Account acc = mgr.cfg.profiles.accountFor(m);
        final CsGhApi.MachineStatus[] stH = {new CsGhApi.MachineStatus()};
        stH[0].vmState = rc.state;
        stH[0].st = "Shutdown".equalsIgnoreCase(rc.state) || "Stopped".equalsIgnoreCase(rc.state) ? CsGhApi.ST_OFF : "Available".equalsIgnoreCase(rc.state) ? CsGhApi.ST_VM_UP : CsGhApi.ST_UNKNOWN;
        stH[0].noServer = true;
        row.setOnClickListener(v -> showMachineConfirm(c, parentD, mgr, m, acc, null, stH[0], pendingTask, refresh, onSync));
        list.addView(row, lpTop(6));
        if (acc != null && !acc.bootSeed.isEmpty()) {
            CsGhApi.probeMachine(m, rc.state, gistUrl, acc.pat, acc.deriveToken(rc.name), ms -> {
                if (!alive[0] || g != gen[0]) return;
                stH[0] = ms; dot.setBackground(Ui.round(colorFor(ms.st), 5, 0, 0));
                sub.setText(rc.repo + " · " + ms.detail);
            });
        }
    }

    private static void showMachineConfirm(final Context c, final Dialog parentD, final CsManager mgr, final CsProfiles.Machine m, final CsProfiles.Account acc, final CsGhApi.RepoInfo knownRepo, final CsGhApi.MachineStatus ms, final String pendingTask, final Runnable refresh, final Runnable onSync) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, m.display(), 16.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        String pat = acc == null ? "" : acc.pat;
        boolean canVm = !m.csName.isEmpty() && !pat.isEmpty();
        boolean hasToken = !m.token.isEmpty() || !ms.usedToken.isEmpty() || (acc != null && !acc.bootSeed.isEmpty());
        if (!ms.usedToken.isEmpty() && m.token.isEmpty()) m.token = ms.usedToken;
        String msg;
        if (ms.st == CsGhApi.ST_READY) msg = "Makine cevrimici (" + ms.detail + "). Baglanilsin mi?";
        else if (ms.st == CsGhApi.ST_CLOSING) msg = "Makine su an kapaniyor (" + ms.detail + "). Tam kapanmasi 15-30 sn surer.";
        else if (ms.st == CsGhApi.ST_VM_UP) msg = (ms.noServer || !hasToken) ? "Codespace VM acik ancak Raphael sunucusu bulunamadi (" + ms.detail + "). Ne yapilsin?" : "Codespace VM acik (" + ms.detail + "). Ne yapilsin?";
        else if (ms.st == CsGhApi.ST_OFF) msg = m.display() + " su an kapali (" + ms.detail + ")." + (canVm ? " Ne yapilsin?" : " Baslatmak icin GitHub PAT ekleyin.");
        else msg = "Durum: " + ms.detail;
        if (acc != null && acc.needsGistScope()) msg += "\n\nNot: Hesaptaki PAT\u0027ta gist izni eksik; tarayicisiz tunel icin PAT\u0027a gist ekleyin.";
        TextView mt = Ui.text(c, msg, 13, Ui.MUTED); mt.setLineSpacing(0, 1.28f); box.addView(mt, lpTop(8));

        final CsMcpClient.CancelFlag mcpProbeCancel = new CsMcpClient.CancelFlag();
        final CsMcpClient.CancelFlag mcpOpCancel = new CsMcpClient.CancelFlag();
        d.setOnDismissListener(di -> { mcpProbeCancel.cancelled = true; mcpOpCancel.cancelled = true; });

        if (ms.st != CsGhApi.ST_CLOSING && (!m.csName.isEmpty() || !m.bestUrl().isEmpty())) {
            LinearLayout mcpBox = new LinearLayout(c);
            mcpBox.setOrientation(LinearLayout.VERTICAL);
            mcpBox.setBackground(Ui.round(Ui.CODEBG, 14, Ui.BORDER, 1));
            mcpBox.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));

            final TextView mcpStatusTv = Ui.text(c, ms.st == CsGhApi.ST_OFF ? "Harici MCP: Kapali (VM uykuda)" : "Harici MCP: Test ediliyor...", 11.5f, Ui.MUTED);
            mcpStatusTv.setLineSpacing(0, 1.2f);
            mcpBox.addView(mcpStatusTv);

            LinearLayout mcpRow = new LinearLayout(c);
            mcpRow.setGravity(Gravity.CENTER_VERTICAL);
            final TextView mcpToggleBtn = Ui.pill(c, "MCP Baslat", 12.5f, 0xFFFFFFFF, Ui.TEXT, 0);
            final TextView mcpCopyBtn = Ui.pill(c, "Kopyala", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER);
            mcpCopyBtn.setEnabled(false);
            mcpCopyBtn.setAlpha(0.42f);

            LinearLayout.LayoutParams tglLp = new LinearLayout.LayoutParams(0, Ui.dp(38), 1f);
            tglLp.rightMargin = Ui.dp(6);
            mcpRow.addView(mcpToggleBtn, tglLp);
            mcpRow.addView(mcpCopyBtn, new LinearLayout.LayoutParams(0, Ui.dp(38), 0.72f));
            mcpBox.addView(mcpRow, lpTop(8));
            box.addView(mcpBox, lpTop(10));

            final CsMcpClient.McpState[] curMcp = { new CsMcpClient.McpState() };
            final boolean[] mcpBusy = { false };

            final Runnable[] applyMcpUi = new Runnable[1];
            applyMcpUi[0] = () -> {
                CsMcpClient.McpState st = curMcp[0];
                boolean on = st != null && st.running && !st.primaryLink.isEmpty();
                if (on) {
                    mcpStatusTv.setText("Harici MCP: " + st.detail);
                    mcpStatusTv.setTextColor(Ui.GREEN);
                    mcpToggleBtn.setText("MCP Kapat");
                    mcpToggleBtn.setTextColor(Ui.RED);
                    mcpToggleBtn.setBackground(Ui.ripple(Ui.round(Ui.SURFACE, 16, Ui.BORDER, 1)));
                    mcpCopyBtn.setEnabled(true);
                    mcpCopyBtn.setAlpha(1f);
                    mcpCopyBtn.setTextColor(0xFFFFFFFF);
                    mcpCopyBtn.setBackground(Ui.ripple(Ui.round(Ui.ACCENT, 16, 0, 0)));
                } else {
                    String dt = (st != null && !st.detail.isEmpty()) ? st.detail : (ms.st == CsGhApi.ST_OFF ? "Kapali (VM uykuda)" : "Kapali");
                    mcpStatusTv.setText("Harici MCP: " + dt);
                    mcpStatusTv.setTextColor(Ui.MUTED);
                    mcpToggleBtn.setText("MCP Baslat");
                    mcpToggleBtn.setTextColor(0xFFFFFFFF);
                    mcpToggleBtn.setBackground(Ui.ripple(Ui.round(Ui.TEXT, 16, 0, 0)));
                    mcpCopyBtn.setEnabled(false);
                    mcpCopyBtn.setAlpha(0.42f);
                    mcpCopyBtn.setTextColor(Ui.MUTED);
                    mcpCopyBtn.setBackground(Ui.ripple(Ui.round(Ui.SURFACE, 16, Ui.BORDER, 1)));
                }
            };

            mcpToggleBtn.setOnClickListener(v -> {
                if (mcpBusy[0]) return;
                mcpProbeCancel.cancelled = true;
                mcpBusy[0] = true;
                mcpToggleBtn.setEnabled(false);
                mcpCopyBtn.setEnabled(false);
                mcpCopyBtn.setAlpha(0.42f);
                boolean isOn = curMcp[0] != null && curMcp[0].running;
                CsMcpClient.StepCb stepCb = new CsMcpClient.StepCb() {
                    @Override public void onStep(String stepMsg) {
                        if (!d.isShowing()) return;
                        mcpStatusTv.setText("Harici MCP: " + stepMsg);
                        mcpStatusTv.setTextColor(Ui.AMBER);
                    }
                    @Override public void onDone(boolean ok, CsMcpClient.McpState st, String doneMsg) {
                        if (refresh != null) refresh.run();
                        if (!d.isShowing()) {
                            Toast.makeText(c, ok ? ("MCP: " + doneMsg) : ("MCP Hata: " + doneMsg), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        mcpBusy[0] = false;
                        mcpToggleBtn.setEnabled(true);
                        curMcp[0] = st != null ? st : new CsMcpClient.McpState();
                        applyMcpUi[0].run();
                        if (!ok) {
                            mcpStatusTv.setText("Harici MCP Hata: " + doneMsg);
                            mcpStatusTv.setTextColor(Ui.RED);
                            Toast.makeText(c, doneMsg, Toast.LENGTH_LONG).show();
                        } else if (curMcp[0].running) {
                            Toast.makeText(c, "MCP hazir! Kopyala ile linki alabilirsiniz.", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(c, doneMsg, Toast.LENGTH_SHORT).show();
                        }
                    }
                };
                if (isOn) CsMcpClient.stopMcp(mgr.cfg, m, acc, mcpOpCancel, stepCb);
                else CsMcpClient.startMcp(mgr.cfg, m, acc, mcpOpCancel, stepCb);
            });

            mcpCopyBtn.setOnClickListener(v -> {
                CsMcpClient.McpState st = curMcp[0];
                if (st == null || !st.running || st.primaryLink.isEmpty()) return;
                android.content.ClipboardManager cm = (android.content.ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Raphael MCP Link", st.primaryLink));
                Toast.makeText(c, "MCP linki kopyalandi!", Toast.LENGTH_SHORT).show();
            });
            mcpCopyBtn.setOnLongClickListener(v -> {
                CsMcpClient.McpState st = curMcp[0];
                if (st == null || !st.running || st.primaryLink.isEmpty()) return false;
                showMcpLinkDialog(c, m, st);
                return true;
            });

            if (ms.st != CsGhApi.ST_OFF) {
                CsMcpClient.probeMcp(mgr.cfg, m, acc, mcpProbeCancel, st -> {
                    if (!d.isShowing() || mcpBusy[0]) return;
                    curMcp[0] = st != null ? st : new CsMcpClient.McpState();
                    applyMcpUi[0].run();
                });
            }
        }

        if (ms.st == CsGhApi.ST_READY) {
            TextView b1 = Ui.pill(c, mgr.mode && m.id.equals(mgr.cfg.profiles.activeId()) ? "MCP Baslat / Gonder" : "Baglan", 13.5f, 0xFFFFFFFF, Ui.TEXT, 0);
            b1.setOnClickListener(v -> { d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss(); mgr.connectMachine(m, ms.liveUrl, ms.cfUrl, ms.cwd, pendingTask); if (onSync != null) onSync.run(); });
            box.addView(b1, lpTop(10));
        } else if (canVm && ms.st != CsGhApi.ST_CLOSING) {
            boolean askServerOrOnly = ms.noServer || m.token.isEmpty() || ms.st == CsGhApi.ST_OFF;
            String srvLbl = askServerOrOnly ? "Server kurulup baslatilsin ve baglansin" : (ms.st == CsGhApi.ST_VM_UP ? "Sunucuyu Bekle ve Baglan" : "Baslat ve Baglan");
            TextView b1 = Ui.pill(c, srvLbl, 13f, 0xFFFFFFFF, Ui.TEXT, 0);
            b1.setOnClickListener(v -> {
                d.dismiss();
                if ((ms.st == CsGhApi.ST_VM_UP && (ms.noServer || m.token.isEmpty())) || (ms.st == CsGhApi.ST_OFF && m.token.isEmpty())) {
                    showMissingServerDialog(c, parentD, mgr, m, acc, knownRepo, ms.st == CsGhApi.ST_OFF, pendingTask, refresh, onSync);
                } else {
                    if (parentD != null && parentD.isShowing()) parentD.dismiss();
                    runVmAction(c, mgr, m, true, pendingTask, onSync);
                }
            });
            box.addView(b1, lpTop(10));
            if (ms.st == CsGhApi.ST_OFF) {
                TextView bOnly = Ui.pill(c, "Sadece Codespaces aktiflestirilsin (sunucusuz)", 12.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
                bOnly.setOnClickListener(v -> { d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss(); runStartOnlyAction(c, mgr, m, onSync); });
                box.addView(bOnly, lpTop(6));
            }
        } else if (ms.st != CsGhApi.ST_CLOSING && !m.bestUrl().isEmpty() && !m.token.isEmpty()) {
            TextView b1 = Ui.pill(c, "Yine de Baglanmayı Dene", 13, 0xFFFFFFFF, Ui.TEXT, 0);
            b1.setOnClickListener(v -> { d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss(); mgr.connectMachine(m, "", "", "", pendingTask); if (onSync != null) onSync.run(); });
            box.addView(b1, lpTop(10));
        }
        if (canVm && ms.st != CsGhApi.ST_OFF && ms.st != CsGhApi.ST_CLOSING) {
            TextView bStop = Ui.pill(c, "Codespace\u0027i Durdur (Kapat)", 12.5f, Ui.RED, Ui.SURFACE, Ui.BORDER);
            bStop.setOnClickListener(v -> CodeUi.showConfirmDialog(c, "Makineyi Durdur", m.display() + " bulut makinesi kapatilsin mi?", "Evet, Durdur", "Vazgec", () -> { d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss(); runVmAction(c, mgr, m, false, "", onSync); }));
            box.addView(bStop, lpTop(6));
        }
        if (canVm && ms.st != CsGhApi.ST_CLOSING) {
            TextView bDel = Ui.pill(c, "Codespace\u0027i Sil", 12f, Ui.RED, Ui.SURFACE, Ui.BORDER);
            bDel.setOnClickListener(v -> CodeUi.showConfirmDialog(c, "Codespace Silinsin mi?", m.display() + " kalici olarak silinecek. Emin misin?", "Evet, Kalici Sil", "Vazgec", () -> { d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss(); runDeleteAction(c, mgr, m, onSync); }));
            box.addView(bDel, lpTop(6));
        }
        TextView bEd = Ui.pill(c, "Makineyi Duzenle / Token Gir", 12f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        bEd.setOnClickListener(v -> { d.dismiss(); showEditMachineDialog(c, mgr, m, refresh); }); box.addView(bEd, lpTop(6));
        TextView bNo = Ui.pill(c, "Iptal", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); bNo.setOnClickListener(v -> d.dismiss()); box.addView(bNo, lpTop(6)); d.show();
    }

    private static void showMcpLinkDialog(final Context c, final CsProfiles.Machine m, final CsMcpClient.McpState st) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, m.display() + " · MCP Linki", 16, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        box.addView(Ui.text(c, st.detail, 11.5f, Ui.GREEN), lpTop(4));

        box.addView(Ui.text(c, "Evrensel MCP Linki (Claude Mobil / ChatGPT / Cursor / Antigravity):", 11.5f, Ui.MUTED), lpTop(10));
        TextView linkTv = Ui.text(c, st.primaryLink, 11.5f, Ui.TEXT);
        linkTv.setTypeface(Typeface.MONOSPACE);
        linkTv.setTextIsSelectable(true);
        linkTv.setBackground(Ui.round(Ui.CODEBG, 10, Ui.BORDER, 1));
        linkTv.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
        box.addView(linkTv, lpTop(4));

        if (!st.devLink.isEmpty() && !st.devLink.equals(st.primaryLink)) {
            box.addView(Ui.text(c, "Yedek DevTunnel Linki (IDE/API):", 11f, Ui.MUTED), lpTop(8));
            TextView devTv = Ui.text(c, st.devLink, 10.5f, Ui.MUTED);
            devTv.setTypeface(Typeface.MONOSPACE);
            devTv.setTextIsSelectable(true);
            devTv.setBackground(Ui.round(Ui.SURFACE, 8, Ui.BORDER, 1));
            devTv.setPadding(Ui.dp(8), Ui.dp(6), Ui.dp(8), Ui.dp(6));
            box.addView(devTv, lpTop(3));
        }

        TextView tip = Ui.text(c, "Claude Mobil: claude.ai > Settings > Connectors > Add custom connector bolumune bu linki ekleyin (Auth: Yok). Mobil uygulamaya otomatik gelir.", 11f, Ui.MUTED);
        tip.setLineSpacing(0, 1.22f);
        box.addView(tip, lpTop(8));

        TextView cpBtn = Ui.pill(c, "Linki Kopyala", 13, 0xFFFFFFFF, Ui.TEXT, 0);
        cpBtn.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Raphael MCP Link", st.primaryLink));
            Toast.makeText(c, "MCP linki kopyalandi!", Toast.LENGTH_SHORT).show();
            d.dismiss();
        });
        box.addView(cpBtn, lpTop(12));

        if (!st.bareUrl.isEmpty() && !st.token.isEmpty()) {
            TextView hdrBtn = Ui.pill(c, "Bearer Header Bilgisi Kopyala", 12, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
            hdrBtn.setOnClickListener(v -> {
                String txt = "URL: " + st.bareUrl + "\nAuthorization: Bearer " + st.token;
                android.content.ClipboardManager cm = (android.content.ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Raphael MCP Header", txt));
                Toast.makeText(c, "URL + Bearer bilgisi kopyalandi!", Toast.LENGTH_SHORT).show();
            });
            box.addView(hdrBtn, lpTop(6));
        }

        TextView cls = Ui.pill(c, "Kapat", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER);
        cls.setOnClickListener(v -> d.dismiss());
        box.addView(cls, lpTop(6));
        d.show();
    }

    private static void showMissingServerDialog(final Context c, final Dialog parentD, final CsManager mgr, final CsProfiles.Machine m, final CsProfiles.Account acc, final CsGhApi.RepoInfo knownRepo, final boolean isOff, final String pendingTask, final Runnable refresh, final Runnable onSync) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, "Sunucu Kurulumu Gerekli", 16, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        TextView mt = Ui.text(c, isOff ? "Bu kapali Codespace'te kayitli sunucu tokeni yok. Tarayicisiz kurulum icin yeni sunuculu Codespace acabilir veya mevcut olani baslatabilirsiniz:" : "GitHub API mevcut acik konteynerin icine dogrudan komut gonderemedigi icin secim yapin:", 12.5f, Ui.MUTED);
        mt.setLineSpacing(0, 1.25f); box.addView(mt, lpTop(8));
        if (acc != null && !m.repo.isEmpty() && m.repo.contains("/")) {
            TextView bFresh = Ui.pill(c, "Sunuculu Yeni Codespace Kur ve Baglan", 12.5f, 0xFFFFFFFF, Ui.TEXT, 0);
            bFresh.setOnClickListener(v -> {
                d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss();
                CsGhApi.RepoInfo rp = knownRepo;
                if (rp == null) {
                    rp = new CsGhApi.RepoInfo(); rp.fullName = m.repo;
                    int sl = m.repo.indexOf('/'); rp.owner = m.repo.substring(0, sl); rp.name = m.repo.substring(sl + 1);
                }
                showCreateCodespaceDialog(c, mgr, acc, rp, null, pendingTask, onSync);
            });
            box.addView(bFresh, lpTop(12));
        }
        if (isOff && acc != null && !acc.bootSeed.isEmpty()) {
            TextView bBoot = Ui.pill(c, "Mevcut Makineyi Baslat ve Baglan", 12.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
            bBoot.setOnClickListener(v -> { d.dismiss(); if (parentD != null && parentD.isShowing()) parentD.dismiss(); runVmAction(c, mgr, m, true, pendingTask, onSync); });
            box.addView(bBoot, lpTop(8));
        }
        TextView bCopy = Ui.pill(c, "Tek Satir Kurulum Komutunu Kopyala", 12.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        bCopy.setOnClickListener(v -> {
            if (acc != null) { acc.ensureSeed(); mgr.cfg.profiles.saveAccount(acc); }
            String seed = acc == null ? CsCrypto.randomSeed() : acc.bootSeed;
            String tok = CsCrypto.deriveToken(seed, m.csName);
            m.token = tok; mgr.cfg.profiles.saveMachine(m);
            String cmd = CsGhApi.oneLineInstallCmd(seed, acc == null ? "" : acc.gistId, acc == null ? "" : acc.pat, m.csName);
            android.content.ClipboardManager cm = (android.content.ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Raphael Install", cmd));
            Toast.makeText(c, "Kurulum komutu kopyalandi! Makine tokeni da kaydedildi.", Toast.LENGTH_LONG).show();
            d.dismiss(); if (refresh != null) refresh.run();
        });
        box.addView(bCopy, lpTop(8));
        TextView bTok = Ui.pill(c, "Sunucu Zaten Kurulu — Token Gir", 12f, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
        bTok.setOnClickListener(v -> { d.dismiss(); showEditMachineDialog(c, mgr, m, refresh); });
        box.addView(bTok, lpTop(8));
        TextView bNo = Ui.pill(c, "Iptal", 12f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); bNo.setOnClickListener(v -> d.dismiss()); box.addView(bNo, lpTop(6)); d.show();
    }

    private static void runProgressDialog(final Context c, final CsManager mgr, String title, final Runnable onSync, final Starter starter) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box); d.setCancelable(false);
        TextView tt = Ui.text(c, title, 16, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        final TextView st = Ui.text(c, "Hazirlaniyor...", 13, Ui.MUTED); st.setLineSpacing(0, 1.28f); box.addView(st, lpTop(8));
        final TextView bgBtn = Ui.pill(c, "Arka Planda Bekle", 12.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        bgBtn.setOnClickListener(v -> d.dismiss()); box.addView(bgBtn, lpTop(14));
        final TextView cBtn = Ui.pill(c, "Islemi Iptal Et", 12.5f, Ui.RED, Ui.SURFACE, Ui.BORDER);
        cBtn.setOnClickListener(v -> { mgr.cancelVmOp(); d.dismiss(); if (onSync != null) onSync.run(); }); box.addView(cBtn, lpTop(6)); d.show();
        starter.start(new CsManager.VmCb() {
            @Override public void onStep(String msg) { if (d.isShowing()) st.setText(msg); }
            @Override public void onDone(boolean ok, String msg) {
                if (onSync != null) onSync.run();
                if (!d.isShowing()) { if (ok) Toast.makeText(c, msg, Toast.LENGTH_SHORT).show(); return; }
                if (ok) { d.dismiss(); Toast.makeText(c, msg, Toast.LENGTH_SHORT).show(); }
                else { st.setText("Hata: " + msg); st.setTextColor(Ui.RED); bgBtn.setVisibility(View.GONE); cBtn.setText("Kapat"); cBtn.setOnClickListener(v -> d.dismiss()); }
            }
        });
    }
    private interface Starter { void start(CsManager.VmCb cb); }

    public static void runVmAction(final Context c, final CsManager mgr, final CsProfiles.Machine m, final boolean start, final String task, final Runnable onSync) {
        runProgressDialog(c, mgr, start ? "Codespace Baslatiliyor" : "Codespace Durduruluyor", onSync, cb -> {
            if (start) mgr.startAndConnect(m, task, cb); else mgr.stopMachine(m, cb);
        });
    }
    private static void runStartOnlyAction(final Context c, final CsManager mgr, final CsProfiles.Machine m, final Runnable onSync) {
        runProgressDialog(c, mgr, "Codespace Aktiflestiriliyor", onSync, cb -> mgr.startOnly(m, cb));
    }
    private static void runDeleteAction(final Context c, final CsManager mgr, final CsProfiles.Machine m, final Runnable onSync) {
        runProgressDialog(c, mgr, "Codespace Siliniyor", onSync, cb -> mgr.deleteMachine(m, cb));
    }
    private static void runCreateAction(final Context c, final CsManager mgr, final CsProfiles.Account acc, final CsGhApi.RepoInfo repo, final String branch, final String machine, final boolean withServer, final boolean commitDev, final boolean emptyRepo, final String devPath, final String task, final Runnable onSync) {
        runProgressDialog(c, mgr, withServer ? "Codespace Kuruluyor" : "Codespace Olusturuluyor", onSync,
            cb -> mgr.createAndStartCodespace(acc, repo, branch, machine, withServer, commitDev, emptyRepo, devPath, task, cb));
    }

    public static void showExitChoice(final Context c, final CsManager mgr, final CsProfiles.Machine m, final boolean hasMsgs, final Runnable onSync) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, "Codespaces Kapat", 16.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        TextView mt = Ui.text(c, "Sadece sohbet modundan mi cikilsin, yoksa bulut makinesi (" + m.display() + ") de durdurulsun mu?", 13, Ui.MUTED); mt.setLineSpacing(0, 1.28f); box.addView(mt, lpTop(8));
        TextView b1 = Ui.pill(c, "Sadece Moddan Cik (VM acik kalsin)", 13, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        b1.setOnClickListener(v -> { d.dismiss(); mgr.deactivate(true, hasMsgs); if (onSync != null) onSync.run(); }); box.addView(b1, lpTop(14));
        TextView b2 = Ui.pill(c, "Modu Kapat ve Codespace\u0027i Durdur", 13, 0xFFFFFFFF, Ui.RED, 0);
        b2.setOnClickListener(v -> { d.dismiss(); runVmAction(c, mgr, m, false, "", onSync); }); box.addView(b2, lpTop(8));
        TextView b3 = Ui.pill(c, "Iptal", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); b3.setOnClickListener(v -> d.dismiss()); box.addView(b3, lpTop(8)); d.show();
    }
    private static void showEditMachineDialog(final Context c, final CsManager mgr, final CsProfiles.Machine existing, final Runnable onSaved) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        final boolean isNew = existing == null || existing.id.isEmpty();
        TextView tt = Ui.text(c, isNew ? "Makine Ekle" : "Makineyi Duzenle", 16.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        final EditText edPaste = inp(c, "Hizli yapistir (URL: ... / TOKEN: ...)", "", true);
        final EditText edLbl = inp(c, "Makine etiketi (orn: Raphael-2)", existing == null ? "" : existing.label, false);
        final EditText edCs = inp(c, "Codespace adi (orn: stunning-fiesta-...)", existing == null ? "" : existing.csName, false);
        final EditText edUrl = inp(c, "https://...-7788.app.github.dev", existing == null ? "" : existing.url, false);
        final EditText edTok = inp(c, "Sunucu Bearer Token (secret.key)", existing == null ? "" : existing.token, false);
        final String[] autoUrl = {CsProfiles.defUrl(edCs.getText().toString())};
        edCs.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int k) {}
            public void onTextChanged(CharSequence s, int a, int b, int k) {}
            public void afterTextChanged(Editable e) {
                String cur = edUrl.getText().toString().trim(), nu = CsProfiles.defUrl(e.toString());
                if (cur.isEmpty() || cur.equals(autoUrl[0])) edUrl.setText(nu); autoUrl[0] = nu;
            }
        });
        edPaste.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int k) {}
            public void onTextChanged(CharSequence s, int a, int b, int k) {}
            public void afterTextChanged(Editable e) {
                String[] kv = CsConfig.parseQuickPaste(e.toString()); if (kv == null) return;
                if (!kv[0].isEmpty()) { edUrl.setText(kv[0]); String cs = CsProfiles.extractCs(kv[0]); if (!cs.isEmpty() && edCs.getText().toString().trim().isEmpty()) edCs.setText(cs); }
                if (!kv[1].isEmpty()) edTok.setText(kv[1]);
            }
        });
        box.addView(edPaste, lpTop(8)); box.addView(edLbl, lpTop(6)); box.addView(edCs, lpTop(6)); box.addView(edUrl, lpTop(6)); box.addView(edTok, lpTop(6));
        final List<CsProfiles.Account> accs = mgr.cfg.profiles.accounts();
        final String[] selAcc = {existing == null ? "" : existing.accountId};
        final TextView accBtn = Ui.pill(c, "", 12, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        Runnable updAcc = () -> { CsProfiles.Account a = selAcc[0].isEmpty() ? null : mgr.cfg.profiles.findAccount(selAcc[0]); accBtn.setText("GitHub PAT: " + (a != null ? a.display() : (accs.isEmpty() ? "Yok" : "Varsayilan (" + accs.get(0).display() + ")")) + "  \u25be"); };
        updAcc.run();
        accBtn.setOnClickListener(v -> {
            if (accs.isEmpty()) { Toast.makeText(c, "Once GitHub Hesaplari ekranindan PAT ekleyin", Toast.LENGTH_SHORT).show(); return; }
            LinearLayout b2 = CodeUi.dialogBox(c); final Dialog d2 = CodeUi.themedDialog(c, b2);
            b2.addView(Ui.text(c, "PAT Hesabi Sec", 15, Ui.TEXT));
            TextView def = Ui.pill(c, "Varsayilan (Ilk PAT)", 12.5f, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
            def.setOnClickListener(v2 -> { selAcc[0] = ""; updAcc.run(); d2.dismiss(); }); b2.addView(def, lpTop(8));
            for (final CsProfiles.Account a : accs) {
                TextView row = Ui.pill(c, a.display(), 12.5f, Ui.TEXT, Ui.SURFACE, Ui.BORDER);
                row.setOnClickListener(v2 -> { selAcc[0] = a.id; updAcc.run(); d2.dismiss(); }); b2.addView(row, lpTop(6));
            }
            d2.show();
        }); box.addView(accBtn, lpTop(8));
        TextView sv = Ui.pill(c, "Kaydet", 13, 0xFFFFFFFF, Ui.TEXT, 0);
        sv.setOnClickListener(v -> {
            CsProfiles.Machine m = existing == null ? new CsProfiles.Machine() : existing;
            m.label = edLbl.getText().toString().trim(); m.csName = edCs.getText().toString().trim();
            m.url = CsConfig.normUrl(edUrl.getText().toString()); m.token = edTok.getText().toString().trim(); m.accountId = selAcc[0];
            if (m.url.isEmpty() && m.csName.isEmpty()) { Toast.makeText(c, "Codespace adi veya URL gerekli", Toast.LENGTH_SHORT).show(); return; }
            mgr.cfg.profiles.saveMachine(m); d.dismiss(); if (onSaved != null) onSaved.run();
        }); box.addView(sv, lpTop(10));
        if (!isNew) {
            TextView dl = Ui.pill(c, "Profili Sil", 12, Ui.RED, Ui.SURFACE, Ui.BORDER);
            dl.setOnClickListener(v -> CodeUi.showConfirmDialog(c, "Profili Sil", existing.display() + " listeden kaldirilsin mi?", "Sil", "Vazgec", () -> { mgr.cfg.profiles.deleteMachine(existing.id); d.dismiss(); if (onSaved != null) onSaved.run(); }));
            box.addView(dl, lpTop(6));
        }
        TextView no = Ui.pill(c, "Iptal", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); no.setOnClickListener(v -> d.dismiss()); box.addView(no, lpTop(6)); d.show();
    }
    public static void showAccountsDialog(final Context c, final CsManager mgr, final Runnable onChanged) {
        showAccountsDialog(c, mgr, "", null, onChanged);
    }
    public static void showAccountsDialog(final Context c, final CsManager mgr, final String pendingTask, final Runnable onSync, final Runnable onChanged) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, "GitHub Hesaplari (PAT)", 16.5f, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        TextView hint = Ui.text(c, "Hesaba dokunarak repolari acabilirsin · Token izni: repo + codespace + gist.", 11, Ui.MUTED); box.addView(hint, lpTop(4));
        ScrollView sv = CodeUi.maxScroll(c, 240); final LinearLayout list = new LinearLayout(c); list.setOrientation(LinearLayout.VERTICAL); sv.addView(list, new ViewGroup.LayoutParams(-1, -2));
        box.addView(sv, lpTop(10));
        final Runnable[] ref = new Runnable[1];
        ref[0] = () -> {
            list.removeAllViews(); List<CsProfiles.Account> accs = mgr.cfg.profiles.accounts();
            if (accs.isEmpty()) { list.addView(Ui.text(c, "Kayitli GitHub PAT yok.", 12, Ui.MUTED)); return; }
            for (final CsProfiles.Account a : accs) {
                LinearLayout row = new LinearLayout(c); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
                row.setBackground(Ui.ripple(Ui.round(Ui.SURFACE, 10, Ui.BORDER, 1)));
                LinearLayout col = new LinearLayout(c); col.setOrientation(LinearLayout.VERTICAL);
                col.addView(Ui.text(c, a.display() + "  ›", 12.5f, Ui.TEXT));
                String scTxt = a.needsGistScope() ? "Uyari: gist izni eksik! (Repolar icin dokun)" : (a.scopes.isEmpty() ? "Repolari acmak icin dokun" : "Repolari ac · " + a.scopes);
                col.addView(Ui.text(c, scTxt, 10.5f, a.needsGistScope() ? Ui.RED : Ui.MUTED), lpTop(2));
                col.setOnClickListener(v -> showAccountReposDialog(c, mgr, a, pendingTask, () -> { if (d.isShowing()) d.dismiss(); if (onSync != null) onSync.run(); }, onChanged));
                row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView tst = Ui.pill(c, "Test", 10.5f, Ui.TEXT, Ui.BUBBLE, 0);
                tst.setOnClickListener(v -> {
                    Toast.makeText(c, "Test ediliyor...", Toast.LENGTH_SHORT).show();
                    CsGhApi.testPat(a.pat, (ok, lg, sc, msg) -> {
                        if (ok) { a.login = lg; a.scopes = sc; a.ensureSeed(); mgr.cfg.profiles.saveAccount(a); ref[0].run(); if (onChanged != null) onChanged.run(); }
                        Toast.makeText(c, ok ? ("OK: " + sc) : msg, Toast.LENGTH_SHORT).show();
                    });
                });
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2); tl.rightMargin = Ui.dp(6); row.addView(tst, tl);
                TextView del = Ui.pill(c, "Sil", 10.5f, Ui.RED, Ui.BUBBLE, 0);
                del.setOnClickListener(v -> { mgr.cfg.profiles.deleteAccount(a.id); ref[0].run(); if (onChanged != null) onChanged.run(); });
                row.addView(del, new LinearLayout.LayoutParams(-2, -2)); list.addView(row, lpTop(6));
            }
        };
        TextView add = Ui.pill(c, "+ PAT Hesabi Ekle", 12.5f, 0xFFFFFFFF, Ui.TEXT, 0);
        add.setOnClickListener(v -> showAddPatDialog(c, mgr, () -> { ref[0].run(); if (onChanged != null) onChanged.run(); })); box.addView(add, lpTop(10));
        TextView df = Ui.pill(c, "Dotfiles Oto-Kurulum Hazirla", 11.5f, Ui.TEXT, Ui.BUBBLE, Ui.BORDER);
        df.setOnClickListener(v -> {
            List<CsProfiles.Account> accs = mgr.cfg.profiles.accounts();
            if (accs.isEmpty()) { Toast.makeText(c, "Once PAT hesabi ekleyin", Toast.LENGTH_SHORT).show(); return; }
            final CsProfiles.Account a = accs.get(0);
            Toast.makeText(c, "Dotfiles hazirlaniyor...", Toast.LENGTH_SHORT).show();
            CsGhApi.setupDotfilesRepo(a.pat, a.login, (ok, msg) -> CodeUi.showConfirmDialog(c, ok ? "Dotfiles Hazir" : "Hata", msg, "Tamam", null, () -> {}));
        });
        box.addView(df, lpTop(6));
        TextView cls = Ui.pill(c, "Kapat", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); cls.setOnClickListener(v -> d.dismiss()); box.addView(cls, lpTop(6)); ref[0].run(); d.show();
    }
    private static void showAddPatDialog(final Context c, final CsManager mgr, final Runnable onAdded) {
        LinearLayout box = CodeUi.dialogBox(c); final Dialog d = CodeUi.themedDialog(c, box);
        TextView tt = Ui.text(c, "GitHub PAT Ekle", 16, Ui.TEXT); tt.setTypeface(Typeface.SERIF, Typeface.BOLD); box.addView(tt);
        final EditText edLbl = inp(c, "Hesap etiketi (orn: Ana Hesap)", "", false);
        final EditText edPat = inp(c, "ghp_... veya github_pat_...", "", false);
        box.addView(edLbl, lpTop(8)); box.addView(edPat, lpTop(6));
        final TextView st = Ui.text(c, "", 11.5f, Ui.MUTED); box.addView(st, lpTop(6));
        final TextView ok = Ui.pill(c, "Dogrula ve Kaydet", 13, 0xFFFFFFFF, Ui.TEXT, 0);
        ok.setOnClickListener(v -> {
            final String pat = edPat.getText().toString().trim(); if (pat.isEmpty()) { Toast.makeText(c, "PAT girin", Toast.LENGTH_SHORT).show(); return; }
            ok.setEnabled(false); st.setText("GitHub dogrulaniyor..."); st.setTextColor(Ui.AMBER);
            CsGhApi.testPat(pat, (valid, login, scopes, msg) -> {
                ok.setEnabled(true);
                if (!valid) { st.setText(msg); st.setTextColor(Ui.RED); return; }
                CsProfiles.Account a = new CsProfiles.Account();
                a.label = edLbl.getText().toString().trim(); a.pat = pat; a.login = login; a.scopes = scopes; a.ensureSeed();
                mgr.cfg.profiles.saveAccount(a); d.dismiss(); if (onAdded != null) onAdded.run();
                Toast.makeText(c, "Hesap eklendi: @" + login + (a.needsGistScope() ? " (gist izni eksik!)" : ""), Toast.LENGTH_LONG).show();
            });
        }); box.addView(ok, lpTop(10));
        TextView no = Ui.pill(c, "Iptal", 12.5f, Ui.MUTED, Ui.SURFACE, Ui.BORDER); no.setOnClickListener(v -> d.dismiss()); box.addView(no, lpTop(6)); d.show();
    }
}
