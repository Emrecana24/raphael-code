package com.raphael.app.codespaces;
import android.content.SharedPreferences;
import org.json.*;
import java.util.*;
public class CsProfiles {
    public static class Account {
        public String id="",label="",pat="",login="",scopes="",gistId="",bootSeed="";
        public JSONObject toJson() throws Exception { return new JSONObject().put("id",id).put("label",label).put("pat",pat).put("login",login).put("scopes",scopes).put("gistId",gistId).put("bootSeed",bootSeed); }
        public static Account from(JSONObject o) { Account a=new Account(); a.id=o.optString("id",""); a.label=o.optString("label",""); a.pat=o.optString("pat",""); a.login=o.optString("login",""); a.scopes=o.optString("scopes",""); a.gistId=o.optString("gistId",""); a.bootSeed=o.optString("bootSeed",""); return a; }
        public String display() { String n=label.isEmpty()?(login.isEmpty()?"GitHub":login):label; return !login.isEmpty()&&!n.equals(login)?n+" (@"+login+")":n; }
        public boolean needsGistScope() { return !scopes.isEmpty()&&!"fine-grained".equals(scopes)&&!scopes.contains("gist"); }
        public boolean needsRepoScope() { return !scopes.isEmpty()&&!"fine-grained".equals(scopes)&&!scopes.contains("repo"); }
        public boolean needsCodespaceScope() { return !scopes.isEmpty()&&!"fine-grained".equals(scopes)&&!scopes.contains("codespace"); }
        public String ensureSeed() { if (bootSeed == null || bootSeed.trim().isEmpty()) bootSeed = CsCrypto.randomSeed(); return bootSeed; }
        public String deriveToken(String csName) { return CsCrypto.deriveToken(bootSeed, csName); }
        public String deriveMcpToken(String csName) { return CsCrypto.deriveMcpToken(bootSeed, csName); }
    }
    public static class Machine {
        public String id="",label="",csName="",repo="",accountId="",url="",tunnelUrl="",token="",live="",mcpUrl="",mcpCfUrl="",mcpToken="";
        public JSONObject toJson() throws Exception { return new JSONObject().put("id",id).put("label",label).put("csName",csName).put("repo",repo).put("accountId",accountId).put("url",url).put("tunnelUrl",tunnelUrl).put("live",live).put("token",token).put("mcpUrl",mcpUrl).put("mcpCfUrl",mcpCfUrl).put("mcpToken",mcpToken); }
        public static Machine from(JSONObject o) { Machine m=new Machine(); m.id=o.optString("id",""); m.label=o.optString("label",""); m.csName=o.optString("csName",""); m.repo=o.optString("repo",""); m.accountId=o.optString("accountId",""); m.url=CsConfig.normUrl(o.optString("url","")); m.tunnelUrl=CsConfig.normUrl(o.optString("tunnelUrl","")); m.live=CsConfig.normUrl(o.optString("live","")); m.token=o.optString("token","").trim(); m.mcpUrl=CsConfig.normUrl(o.optString("mcpUrl","")); m.mcpCfUrl=CsConfig.normUrl(o.optString("mcpCfUrl","")); m.mcpToken=o.optString("mcpToken","").trim(); return m; }
        public String display() { return !label.isEmpty()?label:(!csName.isEmpty()?csName:url); }
        /** Once dogrulanmis canli adres, yoksa kalici app.github.dev adresi, en son yedek tunel. */
        public String bestUrl() { return !live.isEmpty()?CsConfig.normUrl(live):(!url.isEmpty()?CsConfig.normUrl(url):CsConfig.normUrl(tunnelUrl)); }
        public String bestMcpBase() { return !mcpCfUrl.isEmpty()?CsConfig.normUrl(mcpCfUrl):CsConfig.normUrl(mcpUrl); }
        public String bestMcpLink() { String b=bestMcpBase(); return (b.isEmpty()||mcpToken.isEmpty())?"":b+"/mcp/t/"+mcpToken; }
    }
    private final SharedPreferences p;
    public CsProfiles(SharedPreferences sp) { p=sp; migrate(); }
    public static String newId() { return Long.toHexString(System.nanoTime()); }
    public static String defUrl(String cs) { return cs==null||cs.trim().isEmpty()?"":"https://"+cs.trim()+"-7788.app.github.dev"; }
    public static String defMcpUrl(String cs) { return cs==null||cs.trim().isEmpty()?"":"https://"+cs.trim()+"-7789.app.github.dev"; }
    public static String extractCs(String u) { String s=CsConfig.normUrl(u); if(!s.startsWith("https://"))return ""; String h=s.substring(8); int i=h.indexOf(47); if(i>0)h=h.substring(0,i); int x=h.indexOf("-7788.app.github.dev"); return x>0?h.substring(0,x):""; }
    private void migrate() {
        if(p.contains("machines_json"))return;
        String u=CsConfig.normUrl(p.getString("url","")),t=p.getString("token","").trim();
        if(u.isEmpty()&&t.isEmpty())return;
        Machine m=new Machine(); m.id=newId(); m.csName=extractCs(u); m.label=m.csName.isEmpty()?"Mevcut Makine":m.csName; m.url=u; m.token=t;
        writeM(Collections.singletonList(m)); p.edit().putString("active_machine",m.id).apply();
    }
    public List<Account> accounts() { List<Account> l=new ArrayList<>(); try{ JSONArray a=new JSONArray(p.getString("accounts_json","[]")); for(int i=0;i<a.length();i++)l.add(Account.from(a.getJSONObject(i))); }catch(Exception ignored){} return l; }
    private void writeA(List<Account> ls) { try{ JSONArray a=new JSONArray(); for(Account x:ls)a.put(x.toJson()); p.edit().putString("accounts_json",a.toString()).apply(); }catch(Exception ignored){} }
    public void saveAccount(Account a) { if(a.id.isEmpty())a.id=newId(); List<Account> ls=accounts(); int i=0; while(i<ls.size()&&!ls.get(i).id.equals(a.id))i++; if(i<ls.size())ls.set(i,a); else ls.add(a); writeA(ls); }
    public void deleteAccount(String id) { List<Account> ls=accounts(); ls.removeIf(x->x.id.equals(id)); writeA(ls); }
    public Account findAccount(String id) { for(Account a:accounts())if(a.id.equals(id))return a; return null; }
    public List<Machine> machines() { List<Machine> l=new ArrayList<>(); try{ JSONArray a=new JSONArray(p.getString("machines_json","[]")); for(int i=0;i<a.length();i++)l.add(Machine.from(a.getJSONObject(i))); }catch(Exception ignored){} return l; }
    private void writeM(List<Machine> ls) { try{ JSONArray a=new JSONArray(); for(Machine x:ls)a.put(x.toJson()); p.edit().putString("machines_json",a.toString()).apply(); }catch(Exception ignored){} }
    public void saveMachine(Machine m) {
        if(m.id.isEmpty())m.id=newId(); m.url=CsConfig.normUrl(m.url); m.tunnelUrl=CsConfig.normUrl(m.tunnelUrl); m.live=CsConfig.normUrl(m.live); m.token=m.token==null?"":m.token.trim();
        if(m.csName.isEmpty()&&!m.url.isEmpty())m.csName=extractCs(m.url);
        if(m.url.isEmpty()&&!m.csName.isEmpty())m.url=defUrl(m.csName);
        m.mcpUrl=CsConfig.normUrl(m.mcpUrl); m.mcpCfUrl=CsConfig.normUrl(m.mcpCfUrl); m.mcpToken=m.mcpToken==null?"":m.mcpToken.trim();
        if(m.mcpUrl.isEmpty()&&!m.csName.isEmpty())m.mcpUrl=defMcpUrl(m.csName);
        List<Machine> ls=machines(); int i=0; while(i<ls.size()&&!ls.get(i).id.equals(m.id))i++; if(i<ls.size())ls.set(i,m); else ls.add(m);
        writeM(ls); if(m.id.equals(activeId()))syncPrefs(m);
    }
    public void deleteMachine(String id) { List<Machine> ls=machines(); ls.removeIf(x->x.id.equals(id)); writeM(ls); if(id.equals(activeId()))p.edit().remove("active_machine").apply(); }
    public Machine findMachine(String id) { for(Machine m:machines())if(m.id.equals(id))return m; return null; }
    public Machine findByCsName(String n) { if(n==null||n.isEmpty())return null; for(Machine m:machines())if(n.equals(m.csName))return m; return null; }
    public String activeId() { return p.getString("active_machine",""); }
    public Machine active() { return findMachine(activeId()); }
    public void setActive(String id) { Machine m=findMachine(id); p.edit().putString("active_machine",m==null?"":m.id).apply(); if(m!=null)syncPrefs(m); }
    public void syncPrefs(Machine m) { p.edit().putString("url",m.bestUrl()).putString("token",m.token==null?"":m.token.trim()).apply(); }
    public Account accountFor(Machine m) { if(m!=null&&!m.accountId.isEmpty()){ Account a=findAccount(m.accountId); if(a!=null&&!a.pat.isEmpty())return a; } List<Account> ls=accounts(); return ls.isEmpty()?null:ls.get(0); }
    public String patFor(Machine m) { Account a=accountFor(m); return a==null?"":a.pat; }
}
