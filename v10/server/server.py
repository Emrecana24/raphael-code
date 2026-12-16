import os,json,time,hmac,signal,shutil,secrets,zipfile,threading,subprocess
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
B=os.path.expanduser("~/.raphael-cs"); JD=os.path.join(B,"jobs"); UD=os.path.join(B,"undo"); TD=os.path.join(B,"tmp_pull")
for d in (JD,UD,TD): os.makedirs(d,exist_ok=True)
KF=os.path.join(B,"secret.key")
if not os.path.isfile(KF):
  with open(KF,"w") as f: f.write(secrets.token_urlsafe(24))
  os.chmod(KF,0o600)
TK=open(KF).read().strip(); ST=time.time(); LK=threading.Lock(); JOBS={}; SEQ=0
RD_MAX_LINES=1000; RD_MAX_CHARS=120000; RD_FILE_MAX=8*1048576; OUT_MAX=64000
def def_cwd():
  try:
    md=json.load(open("/workspaces/.codespaces/shared/merged_devcontainer.json",encoding="utf-8"))
    wf=str(md.get("workspaceFolder") or "").strip()
    if wf and os.path.isdir(wf): return wf
  except Exception: pass
  try:
    rp=os.environ.get("GITHUB_REPOSITORY","").strip()
    if not rp and os.path.isfile("/workspaces/.codespaces/shared/user-secrets-envs.json"):
      rp=str(json.load(open("/workspaces/.codespaces/shared/user-secrets-envs.json",encoding="utf-8")).get("GITHUB_REPOSITORY") or "").strip()
    if rp and "/" in rp:
      cand=os.path.join("/workspaces",rp.split("/")[-1])
      if os.path.isdir(cand): return cand
  except Exception: pass
  try:
    ds=[os.path.join("/workspaces",x) for x in sorted(os.listdir("/workspaces")) if not x.startswith(".") and os.path.isdir(os.path.join("/workspaces",x))]
    if len(ds)==1: return ds[0]
  except Exception: pass
  return os.getcwd()
CWD=def_cwd()
def get_cs():
  v=os.environ.get("CODESPACE_NAME","").strip()
  if v: return v
  try:
    md=json.load(open("/workspaces/.codespaces/shared/merged_devcontainer.json",encoding="utf-8"))
    v=str((md.get("remoteEnv") or {}).get("CODESPACE_NAME") or "").strip()
    if v: return v
  except Exception: pass
  try:
    return str(json.load(open("/workspaces/.codespaces/shared/user-secrets-envs.json",encoding="utf-8")).get("CODESPACE_NAME") or "").strip()
  except Exception: return ""
CS_REAL=os.path.realpath(B); TD_REAL=os.path.realpath(TD); UM=os.path.join(UD,"meta.json")
SKIP={".git",".gradle","build","node_modules",".raphael-cs",".raphael_undo"}
def rpath(p):
  with LK: b=CWD
  q=(p or "").strip()
  rp=os.path.realpath(b if not q or q=="." else (q if os.path.isabs(q) else os.path.join(b,q)))
  if rp==CS_REAL or rp.startswith(CS_REAL+os.sep): raise PermissionError("~/.raphael-cs engelli")
  return rp
def rdisp(p):
  with LK: b=os.path.realpath(CWD)
  if p==b: return "."
  if p.startswith(b+os.sep): return p[len(b)+1:].replace(os.sep,"/")
  return p
def is_txt(p):
  try:
    with open(p,"rb") as f: return b"\x00" not in f.read(2048)
  except Exception: return False
def szs(n): return "%.1f MB"%(n/1048576.0) if n>=1048576 else "%d KB"%max(1,n//1024)
def ltag(p):
  if os.path.getsize(p)>262144 or not is_txt(p): return ""
  try:
    with open(p,"r",encoding="utf-8",errors="replace") as f: return ", %d sat"%sum(1 for _ in f)
  except Exception: return ""
def uread():
  try:
    if os.path.isfile(UM): return json.load(open(UM,encoding="utf-8"))
  except Exception: pass
  return []
def uwrite(a): open(UM,"w",encoding="utf-8").write(json.dumps(a,ensure_ascii=False))
def ucnt():
  with LK: return len(uread())
def uback(op,t,s=None):
  with LK:
    a=uread(); ex=os.path.isfile(t); e={"op":op,"t":t,"s":s,"ex":ex}
    if ex and os.path.getsize(t)<=5*1048576:
      bk="bk_%d"%time.time_ns(); shutil.copy2(t,os.path.join(UD,bk)); e["bk"]=bk
    a.append(e)
    while len(a)>12:
      o=a.pop(0)
      if o.get("bk"):
        try: os.remove(os.path.join(UD,o["bk"]))
        except Exception: pass
    uwrite(a)
def undo_last():
  with LK:
    a=uread()
    if not a: return False,"Geri alinacak islem yok",0
    e=a.pop(); uwrite(a); rem=len(a)
  t=e.get("t",""); op=e.get("op","")
  try:
    if op=="MOVE":
      s=e.get("s",""); os.makedirs(os.path.dirname(s),exist_ok=True); shutil.move(t,s); return True,"Geri alindi: "+rdisp(s),rem
    if not e.get("ex"):
      if os.path.isfile(t): os.remove(t)
      return True,"Yeni dosya silindi: "+rdisp(t),rem
    bk=e.get("bk","")
    if bk:
      bf=os.path.join(UD,bk)
      if os.path.isfile(bf): os.makedirs(os.path.dirname(t),exist_ok=True); shutil.copy2(bf,t); os.remove(bf); return True,"Geri yuklendi: "+rdisp(t),rem
  except Exception as ex: return False,"Geri alma hatasi: "+str(ex),rem
  return False,"Yedek bulunamadi",rem
def sdir(d): return sorted(os.listdir(d),key=lambda x:(0 if os.path.isdir(os.path.join(d,x)) else 1,0 if x=="RAPHAEL.md" else 1,x.lower()))
def fs_tree(p):
  d=rpath(p)
  if not os.path.isdir(d): return False,"Klasor yok","HATA: Klasor bulunamadi: "+p
  ls=[]
  def wk(dp,dep):
    if dep>6 or len(ls)>=200: return
    try: ks=sdir(dp)
    except Exception: return
    for x in ks:
      if len(ls)>=200: break
      if x in SKIP: continue
      fp=os.path.join(dp,x)
      if os.path.isdir(fp): ls.append("D "+rdisp(fp)+"/"); wk(fp,dep+1)
      elif os.path.isfile(fp): ls.append("F "+rdisp(fp)+" ("+szs(os.path.getsize(fp))+ltag(fp)+")")
  wk(d,0); md="  [* RAPHAEL.md]" if os.path.isfile(os.path.join(d,"RAPHAEL.md")) else ""
  h="DIZIN: "+rdisp(d)+md+" (%d oge)"%len(ls); out=h+"\n"+"\n".join(ls)+(("\n... (200 oge siniri)") if len(ls)>=200 else "")
  return True,h,out.strip()
def fs_list(p):
  d=rpath(p)
  if not os.path.isdir(d): return False,"Klasor yok","HATA: Klasor bulunamadi"
  ls=[]
  for x in sdir(d):
    if x in SKIP: continue
    fp=os.path.join(d,x)
    ls.append("D "+rdisp(fp)+"/" if os.path.isdir(fp) else "F "+rdisp(fp)+" ("+szs(os.path.getsize(fp))+ltag(fp)+")")
  h="KLASOR: "+rdisp(d)+" (%d oge)"%len(ls); return True,"%d oge"%len(ls),(h+"\n"+"\n".join(ls)).strip()
def fs_read(p,sL,eL):
  f=rpath(p)
  if not os.path.isfile(f): return False,"Yok","HATA: Dosya yok: "+p
  if os.path.getsize(f)>RD_FILE_MAX: return False,"Buyuk","HATA: 8 MB sinirini asiyor; @read ile aralik ver veya @sh sed -n kullan"
  if not is_txt(f): return False,"Ikili","HATA: Ikili dosya; @attach veya @pull kullan (%s)"%szs(os.path.getsize(f))
  ls=open(f,"r",encoding="utf-8",errors="replace").read().splitlines(); tot=len(ls); rp=rdisp(f)
  if tot==0: return True,rp+" (bos)","DOSYA: "+rp+" (0 satir)"
  a=min(sL,tot) if sL>0 else 1; b=min(tot,eL) if eL>0 else min(tot,a+RD_MAX_LINES-1); b=max(a,min(b,a+RD_MAX_LINES-1))
  out=[]; ch=0; last=a-1
  for i in range(a,b+1):
    ln="%d| %s"%(i,ls[i-1])
    if len(ln)>2000: ln=ln[:2000]+" ...[satir kisaltildi]"
    if ch+len(ln)+1>RD_MAX_CHARS and last>=a: break
    ch+=len(ln)+1; out.append(ln); last=i
  b=last
  out.insert(0,"DOSYA: "+rp+" [satir %d-%d / %d]"%(a,b,tot))
  if b<tot: out.append("--- Devami: @read %s %d-%d ---"%(rp,b+1,min(tot,b+RD_MAX_LINES)))
  return True,"%s (%d-%d/%d)"%(rp,a,b,tot),"\n".join(out)
def fs_search(q,p):
  q=(q or "").strip()
  if not q: return False,"Bos","HATA: Arama kelimesi bos"
  d=rpath(p)
  if not os.path.isdir(d): return False,"Yok","HATA: Klasor yok"
  nl=q.lower(); hits=[]
  for rt,ds,fs in os.walk(d):
    ds[:]=[x for x in sorted(ds) if x not in SKIP]
    for fn in sorted(fs):
      if len(hits)>=50: break
      fp=os.path.join(rt,fn)
      if os.path.getsize(fp)>524288 or not is_txt(fp): continue
      try:
        for idx,ln in enumerate(open(fp,"r",encoding="utf-8",errors="replace"),1):
          if nl in ln.lower():
            tr=ln.strip(); hits.append("%s:%d: %s"%(rdisp(fp),idx,tr[:140]+("..." if len(tr)>140 else "")))
            if len(hits)>=50: break
      except Exception: pass
  return True,"%d eslesme"%len(hits),("ARAMA: "+q+" (%d eslesme)\n"%len(hits)+"\n".join(hits)).strip()
def fs_write(p,c):
  f=rpath(p)
  if os.path.isdir(f): return False,"Klasor","HATA: Hedef klasor"
  uback("WRITE",f); pd=os.path.dirname(f)
  if pd: os.makedirs(pd,exist_ok=True)
  t=c or ""
  if t and not t.endswith("\n"): t+="\n"
  open(f,"w",encoding="utf-8",newline="").write(t); rp=rdisp(f); ln=t.count("\n")
  return True,"Yazildi: %s (%d sat)"%(rp,ln),"OK: %s (%d sat, %s)"%(rp,ln,szs(os.path.getsize(f)))
def fs_patch(p,o,n):
  f=rpath(p)
  if not os.path.isfile(f): return False,"Yok","HATA: Dosya yok: "+p
  raw=open(f,"r",encoding="utf-8",errors="replace").read(); cr="\r\n" in raw; nm=raw.replace("\r\n","\n")
  o2=(o or "").replace("\r\n","\n"); n2=(n or "").replace("\r\n","\n")
  if not o2: return False,"Bos","HATA: OLD blogu bos"
  c=nm.count(o2)
  if c==0: return False,"Yok","HATA: OLD bulunamadi; @read ile kontrol et"
  if c>1: return False,"Coklu","HATA: OLD %d yerde geciyor"%c
  uback("PATCH",f); res=nm.replace(o2,n2,1)
  if cr: res=res.replace("\n","\r\n")
  open(f,"w",encoding="utf-8",newline="").write(res); rp=rdisp(f)
  return True,"Guncellendi: "+rp,"OK: Guncellendi -> "+rp
def fs_move(s,d):
  f1,f2=rpath(s),rpath(d)
  if not os.path.exists(f1): return False,"Yok","HATA: Kaynak yok: "+s
  if os.path.exists(f2): return False,"Var","HATA: Hedef mevcut: "+d
  pd=os.path.dirname(f2)
  if pd: os.makedirs(pd,exist_ok=True)
  uback("MOVE",f2,f1); shutil.move(f1,f2); return True,"Tasindi: "+rdisp(f2),"OK: -> "+rdisp(f2)
def fs_del(p):
  f=rpath(p)
  if not os.path.exists(f): return False,"Yok","HATA: Oge yok: "+p
  if os.path.isdir(f) and os.listdir(f): return False,"Dolu","HATA: Klasor bos degil"
  rp=rdisp(f)
  if os.path.isfile(f): uback("DELETE",f); os.remove(f)
  else: os.rmdir(f)
  return True,"Silindi: "+rp,"OK: Silindi -> "+rp
def fs_zip(raw):
  if not raw: return False,"Eksik","HATA: @zip hedef.zip kaynak..."
  if len(raw)==1:
    x=raw[0]; rx=rpath(x)
    if x.lower().endswith(".zip") and not os.path.exists(rx): oa=x; ss=["."]
    else: ss=[x]; bn=os.path.basename(rx) or "codespaces"; oa=(bn+"_p" if bn.lower().endswith(".zip") else bn)+".zip"
  else:
    f0,fn=raw[0],raw[-1]
    if f0.lower().endswith(".zip"): oa,ss=f0,raw[1:]
    elif fn.lower().endswith(".zip"): oa,ss=fn,raw[:-1]
    elif len(raw)==2 and os.path.exists(rpath(f0)) and not os.path.exists(rpath(fn)): ss,oa=[f0],fn+".zip"
    else: oa,ss="paket.zip",raw
  of=rpath(oa)
  if os.path.isdir(of): return False,"Klasor","HATA: Hedef klasor"
  sfs=[rpath(x) for x in ss]
  for sf in sfs:
    if not os.path.exists(sf): return False,"Yok","HATA: Kaynak yok"
  pd=os.path.dirname(of)
  if pd: os.makedirs(pd,exist_ok=True)
  tmp=of+".tmp"; oc=os.path.realpath(of); tc=os.path.realpath(tmp); cnt=[0]; bs=[0]; cw=os.path.realpath(CWD)
  try:
    with zipfile.ZipFile(tmp,"w",zipfile.ZIP_DEFLATED) as zf:
      for sf in sfs:
        pr="" if sf==cw else os.path.basename(sf)
        def az(fp,en):
          rp=os.path.realpath(fp)
          if rp in (oc,tc) or (en and os.path.basename(fp) in SKIP): return
          if os.path.isdir(fp):
            for k in sorted(os.listdir(fp)): az(os.path.join(fp,k), k if not en else en+"/"+k)
            return
          if not os.path.isfile(fp): return
          cnt[0]+=1; bs[0]+=os.path.getsize(fp)
          if cnt[0]>3000 or bs[0]>100*1048576: raise ValueError("ZIP siniri asildi")
          zf.write(fp,en)
        az(sf,pr)
  except Exception:
    if os.path.exists(tmp): os.remove(tmp)
    raise
  if cnt[0]==0: os.remove(tmp); return False,"Bos","HATA: Paketlenecek dosya yok"
  uback("WRITE",of); os.replace(tmp,of); rp=rdisp(of); sz=os.path.getsize(of)
  return True,"ZIP: %s (%d, %s)"%(rp,cnt[0],szs(sz)),"OK: %s (%d dosya, %s)"%(rp,cnt[0],szs(sz))
def fs_pull_plan(p,az):
  now=time.time()
  for fn in os.listdir(TD):
    fp=os.path.join(TD,fn)
    try:
      if now-os.path.getmtime(fp)>600: os.remove(fp)
    except Exception: pass
  rp=rpath(p)
  if not os.path.exists(rp): return {"ok":False,"err":"Bulunamadi: "+p}
  if os.path.isfile(rp):
    sz=os.path.getsize(rp)
    if sz>30*1048576: return {"ok":False,"err":"30 MB siniri asildi"}
    return {"ok":True,"is_dir":False,"zipped":False,"files":[{"remote":rp,"rel":rdisp(rp),"sub":os.path.basename(rp),"name":os.path.basename(rp),"size":sz}]}
  fs=[]; tot=0
  for rt,ds,fls in os.walk(rp):
    ds[:]=[x for x in sorted(ds) if x not in SKIP]
    for fn in sorted(fls):
      fp=os.path.join(rt,fn); fs.append(fp); tot+=os.path.getsize(fp)
      if len(fs)>=15 or tot>30*1048576: break
    if len(fs)>=15 or tot>30*1048576: break
  if not fs: return {"ok":False,"err":"Klasor bos: "+p}
  if az or len(fs)>12 or tot>30*1048576:
    zp=os.path.join(TD,"pull_%d.zip"%time.time_ns()); cnt=0; bs=0
    with zipfile.ZipFile(zp,"w",zipfile.ZIP_DEFLATED) as zf:
      for rt,ds,fls in os.walk(rp):
        ds[:]=[x for x in sorted(ds) if x not in SKIP]
        for fn in sorted(fls):
          fp=os.path.join(rt,fn); cnt+=1; bs+=os.path.getsize(fp)
          if cnt>3000 or bs>100*1048576: zf.close(); os.remove(zp); return {"ok":False,"err":"Klasor > 100 MB"}
          zf.write(fp,os.path.relpath(fp,rp).replace(os.sep,"/"))
    zsz=os.path.getsize(zp)
    if zsz>30*1048576: os.remove(zp); return {"ok":False,"err":"ZIP > 30 MB"}
    rn=rdisp(rp); rn=(os.path.basename(rp) or "codespaces") if rn in (".","") else rn.rstrip("/")
    return {"ok":True,"is_dir":True,"zipped":True,"files":[{"remote":zp,"rel":rn+".zip","sub":os.path.basename(rn)+".zip","name":os.path.basename(rn)+".zip","size":zsz}]}
  return {"ok":True,"is_dir":True,"zipped":False,"files":[{"remote":fp,"rel":rdisp(fp),"sub":os.path.relpath(fp,rp).replace(os.sep,"/"),"name":os.path.basename(fp),"size":os.path.getsize(fp)} for fp in fs]}
def rout(p):
  if not os.path.isfile(p): return 0,False,""
  sz=os.path.getsize(p)
  with open(p,"rb") as f:
    if sz<=OUT_MAX: return sz,False,f.read().decode("utf-8","replace")
    hb=6000; tb=OUT_MAX-hb
    h=f.read(hb).decode("utf-8","replace"); f.seek(max(0,sz-tb)); t=f.read().decode("utf-8","replace")
    return sz,True,h+"\n\n... ["+str(sz-OUT_MAX)+" B kisaltildi; tam cikti icin komutu > dosya ile yonlendirip @read kullan] ...\n\n"+t
def build_env():
  e=os.environ.copy()
  for p in ("/workspaces/.codespaces/shared/user-secrets-envs.json","/workspaces/.codespaces/shared/environment-variables.json"):
    if os.path.isfile(p):
      try:
        for k,v in json.load(open(p,encoding="utf-8")).items():
          if isinstance(v,str) and v: e[k]=v
      except Exception: pass
  return e
def runj(jid,cmd,cwd,to):
  j=JOBS[jid]
  try:
    with open(j["log"],"wb") as lf:
      p=subprocess.Popen(["bash","-lc",cmd],cwd=cwd,env=build_env(),stdin=subprocess.DEVNULL,stdout=lf,stderr=subprocess.STDOUT,start_new_session=True)
      j["pid"]=p.pid; t0=time.time()
      while p.poll() is None:
        if time.time()-t0>to:
          j["to"]=True
          try: os.killpg(p.pid,signal.SIGTERM)
          except Exception: pass
          time.sleep(1.5)
          if p.poll() is None:
            try: os.killpg(p.pid,signal.SIGKILL)
            except Exception: pass
          break
        time.sleep(0.25)
      j["code"]=p.returncode
  except Exception as e:
    with open(j["log"],"a",encoding="utf-8") as lf: lf.write("\nERR: "+str(e))
    j["code"]=-1
  j["done"]=True; j["end"]=time.time()
class H(BaseHTTPRequestHandler):
  def log_message(self,*a): pass
  def sj(self,c,o):
    b=json.dumps(o,ensure_ascii=False).encode("utf-8"); self.send_response(c); self.send_header("Content-Type","application/json; charset=utf-8"); self.send_header("Content-Length",str(len(b))); self.end_headers(); self.wfile.write(b)
  def auth(self):
    h=self.headers.get("Authorization") or self.headers.get("X-Raphael-Auth") or ""
    if not h.startswith("Bearer "): self.sj(401,{"ok":False,"err":"unauthorized"}); return False
    if not hmac.compare_digest(h[7:].strip(),TK): self.sj(403,{"ok":False,"err":"forbidden"}); return False
    return True
  def body(self):
    n=int(self.headers.get("Content-Length","0") or 0)
    if n>8*1048576: raise ValueError("too-large")
    return json.loads(self.rfile.read(n).decode("utf-8")) if n>0 else {}
  def do_GET(self):
    global CWD
    if not self.auth(): return
    p=self.path.split("?",1)[0]
    if p=="/health":
      with LK:
        if not os.path.isdir(CWD): CWD=def_cwd()
        rn=sum(1 for j in JOBS.values() if not j["done"]); c=CWD
      try: cfu=open(os.path.join(B,"cf.url")).read().strip() if os.path.isfile(os.path.join(B,"cf.url")) else ""
      except Exception: cfu=""
      return self.sj(200,{"ok":True,"cs":get_cs(),"cwd":c,"up":int(time.time()-ST),"running":rn,"ver":4,"undo":ucnt(),"cf_url":cfu,"limits":{"read_lines":RD_MAX_LINES,"read_chars":RD_MAX_CHARS,"exec_out":OUT_MAX}})
    if p.startswith("/job/"):
      j=JOBS.get(p[5:])
      if not j: return self.sj(404,{"ok":False,"err":"no-job"})
      sz,tr,out=rout(j["log"]); el=round((j["end"] or time.time())-j["start"],2)
      return self.sj(200,{"ok":True,"job_id":p[5:],"done":j["done"],"exit_code":j["code"],"timed_out":j["to"],"elapsed":el,"bytes":sz,"truncated":tr,"output":out,"cwd":j["cwd"]})
    self.sj(404,{"ok":False,"err":"not-found"})
  def do_POST(self):
    global CWD,SEQ
    if not self.auth(): return
    p=self.path.split("?",1)[0]
    try: d=self.body()
    except Exception as e: return self.sj(400,{"ok":False,"err":str(e)})
    try:
      if p=="/cs/set_gist":
        gf=os.path.join(B,"gist.json"); gid=str(d.get("gist_id") or "").strip(); pat=str(d.get("pat") or "").strip()
        if not gid or not pat: return self.sj(400,{"ok":False,"err":"missing-gist-or-pat"})
        open(gf,"w",encoding="utf-8").write(json.dumps({"gist_id":gid,"pat":pat,"cs":get_cs()}))
        os.chmod(gf,0o600)
        try: subprocess.Popen(["python3",os.path.join(B,"gist_sync.py")],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        except Exception: pass
        return self.sj(200,{"ok":True})
      if p=="/cd":
        nd=rpath(d.get("path") or "")
        if not os.path.isdir(nd): return self.sj(400,{"ok":False,"err":"no-dir: "+nd})
        with LK: CWD=nd
        return self.sj(200,{"ok":True,"cwd":nd,"undo":ucnt()})
      if p.startswith("/fs/"):
        if p=="/fs/pull_plan": return self.sj(200,fs_pull_plan(d.get("path") or "",bool(d.get("as_zip",False))))
        if p=="/fs/pull_file":
          rawp=str(d.get("path") or ""); rp=os.path.realpath(rawp); it=rp.startswith(TD_REAL+os.sep)
          if not it: rp=rpath(rawp)
          if not os.path.isfile(rp) or os.path.getsize(rp)>30*1048576: return self.sj(400,{"ok":False,"err":"Dosya uygun degil"})
          sz=os.path.getsize(rp); self.send_response(200); self.send_header("Content-Type","application/octet-stream"); self.send_header("Content-Length",str(sz)); self.end_headers()
          try:
            with open(rp,"rb") as f:
              while True:
                ch=f.read(65536)
                if not ch: break
                self.wfile.write(ch)
          finally:
            if it:
              try: os.remove(rp)
              except Exception: pass
          return
        if p=="/fs/tree": ok,sm,out=fs_tree(d.get("path") or "")
        elif p=="/fs/list": ok,sm,out=fs_list(d.get("path") or "")
        elif p=="/fs/read": ok,sm,out=fs_read(d.get("path") or "",int(d.get("start") or 0),int(d.get("end") or 0))
        elif p=="/fs/search": ok,sm,out=fs_search(d.get("query") or "",d.get("path") or "")
        elif p=="/fs/mkdir":
          f=rpath(d.get("path") or "")
          if os.path.isfile(f): ok,sm,out=False,"Cakisma","HATA: Bu isimde dosya var"
          else: os.makedirs(f,exist_ok=True); rp=rdisp(f); ok,sm,out=True,"Klasor: "+rp,"OK: -> "+rp
        elif p=="/fs/write": ok,sm,out=fs_write(d.get("path") or "",d.get("content") or "")
        elif p=="/fs/patch": ok,sm,out=fs_patch(d.get("path") or "",d.get("old") or "",d.get("new") or "")
        elif p=="/fs/move": ok,sm,out=fs_move(d.get("src") or "",d.get("dst") or "")
        elif p=="/fs/delete": ok,sm,out=fs_del(d.get("path") or "")
        elif p=="/fs/zip": ok,sm,out=fs_zip(d.get("args") or [])
        elif p=="/fs/undo": ok,sm,uc=undo_last(); return self.sj(200,{"ok":ok,"summary":sm,"output":sm,"cwd":CWD,"undo":uc})
        else: return self.sj(404,{"ok":False,"err":"not-found"})
        return self.sj(200,{"ok":ok,"summary":sm,"output":out,"cwd":CWD,"undo":ucnt()})
    except Exception as e: return self.sj(200 if p.startswith("/fs/") else 400,{"ok":False,"summary":"Hata","output":"HATA: "+str(e),"err":str(e),"cwd":CWD,"undo":ucnt()})
    if p=="/exec":
      cmd=str(d.get("cmd") or "").strip()
      if not cmd: return self.sj(400,{"ok":False,"err":"empty-cmd"})
      with LK:
        SEQ+=1; jid=f"j{SEQ}_{int(time.time())}"; jc=str(d.get("cwd") or CWD)
        if not os.path.isdir(jc): jc=CWD
        to=max(5,min(3600,int(d.get("timeout") or 600)))
        JOBS[jid]={"log":os.path.join(JD,jid+".log"),"cwd":jc,"done":False,"code":None,"to":False,"pid":None,"start":time.time(),"end":None}
        if len(JOBS)>40:
          for k in sorted([k for k,v in JOBS.items() if v["done"]],key=lambda k:JOBS[k]["start"])[:20]:
            try: os.remove(JOBS[k]["log"])
            except Exception: pass
            JOBS.pop(k,None)
      threading.Thread(target=runj,args=(jid,cmd,jc,to),daemon=True).start(); return self.sj(200,{"ok":True,"job_id":jid,"cwd":jc})
    if p.startswith("/kill/"):
      j=JOBS.get(p[6:])
      if not j: return self.sj(404,{"ok":False,"err":"no-job"})
      pid=j.get("pid"); k=False
      if pid and not j["done"]:
        try: os.killpg(pid,signal.SIGTERM); k=True
        except Exception: pass
        def fk(pg,jb):
          time.sleep(1.0)
          if not jb["done"]:
            try: os.killpg(pg,signal.SIGKILL)
            except Exception: pass
        threading.Thread(target=fk,args=(pid,j),daemon=True).start()
      return self.sj(200,{"ok":True,"killed":k})
    self.sj(404,{"ok":False,"err":"not-found"})
if __name__=="__main__":
  port=int(os.environ.get("RPH_CS_PORT","7788"))
  ThreadingHTTPServer.allow_reuse_address=True; ThreadingHTTPServer.daemon_threads=True
  ThreadingHTTPServer(("0.0.0.0",port),H).serve_forever()
