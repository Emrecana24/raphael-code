package com.raphael.app.codespaces;
import android.content.*;
import java.util.Locale;
public class CsConfig {
    private final SharedPreferences p;
    public final CsProfiles profiles;
    public CsConfig(Context c) { p = c.getSharedPreferences("raphael_cs", Context.MODE_PRIVATE); profiles = new CsProfiles(p); }
    public String getUrl() { CsProfiles.Machine m = profiles.active(); return m != null && !m.bestUrl().isEmpty() ? m.bestUrl() : normUrl(p.getString("url", "")); }
    public void setUrl(String u) { String nu = normUrl(u); p.edit().putString("url", nu).apply(); CsProfiles.Machine m = profiles.active(); if (m != null) { m.url = nu; m.tunnelUrl = ""; m.live = ""; profiles.saveMachine(m); } }
    public String getToken() { CsProfiles.Machine m = profiles.active(); return m != null && !m.token.isEmpty() ? m.token.trim() : p.getString("token", "").trim(); }
    public void setToken(String t) { String nt = t == null ? "" : t.trim(); p.edit().putString("token", nt).apply(); CsProfiles.Machine m = profiles.active(); if (m != null) { m.token = nt; profiles.saveMachine(m); } }
    public String activeLabel() { CsProfiles.Machine m = profiles.active(); return m != null ? m.display() : ""; }
    /** 0 = Guvenli (her degistiren islem onay ister), 1 = Ozgur (8 tur otomatik), 2 = Tam Otonom (sinirsiz, takilmaz). */
    public static final int MODE_SAFE = 0, MODE_FREE = 1, MODE_FULL = 2;
    public int getMode() {
        if (p.contains("csmode")) return Math.max(0, Math.min(2, p.getInt("csmode", 0)));
        // eski surumlerden tasima
        if (p.getBoolean("auto", false)) return p.getBoolean("unlimited", false) ? MODE_FULL : MODE_FREE;
        return MODE_SAFE;
    }
    public void setMode(int m) { m = Math.max(0, Math.min(2, m)); p.edit().putInt("csmode", m).putBoolean("auto", m >= 1).putBoolean("unlimited", m == 2).apply(); }
    public int nextMode() { int n = (getMode() + 1) % 3; setMode(n); return n; }
    public static String modeLabel(int m) { return m == MODE_FULL ? "Tam Otonom" : m == MODE_FREE ? "Ozgur" : "Guvenli"; }
    public boolean isAuto() { return getMode() >= MODE_FREE; }
    public void setAuto(boolean a) { setMode(a ? MODE_FREE : MODE_SAFE); }
    public boolean isUnlimited() { return getMode() == MODE_FULL; }
    public void setUnlimited(boolean u) { setMode(u ? MODE_FULL : (isAuto() ? MODE_FREE : MODE_SAFE)); }
    public static java.io.File localRoot(Context c) { java.io.File d = new java.io.File(android.os.Environment.getExternalStorageDirectory(), "raphael/codespaces"); if (!d.exists()) d.mkdirs(); if (!d.isDirectory()) { d = new java.io.File(c.getExternalFilesDir(null), "codespaces"); d.mkdirs(); } return d; }
    // v10: varsayilan 600 sn, en fazla 3600 sn (APK derlemesi gibi uzun isler icin). Eski 180 sn ayari yok sayilir.
    public int getTimeout() { return Math.max(10, Math.min(3600, p.getInt("timeout_v10", 600))); }
    public void setTimeout(int s) { p.edit().putInt("timeout_v10", Math.max(10, Math.min(3600, s))).apply(); }
    public boolean isConfigured() { return !getUrl().isEmpty() && !getToken().isEmpty(); }
    public static String normUrl(String u) { if (u == null) return ""; String s = u.trim(); if (s.isEmpty()) return ""; if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s; while (s.endsWith("/")) s = s.substring(0, s.length() - 1); return s; }
    public static String[] parseQuickPaste(String raw) { if (raw == null) return null; String u = null, t = null; for (String ln : raw.replace("\r", "").split("\n")) { String s = ln.trim(), up = s.toUpperCase(Locale.US); if (up.startsWith("URL:")) u = normUrl(s.substring(4)); else if (up.startsWith("TOKEN:")) t = s.substring(6).trim(); } return (u != null || t != null) ? new String[]{u == null ? "" : u, t == null ? "" : t} : null; }
}
