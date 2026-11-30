import pyarrow.parquet as pq, re, hashlib, sys, os
D="/home/user/lmdata/"; O=D+"corpus/"
def h(s): return int(hashlib.md5(s.encode()).hexdigest()[:6],16)
def clean(s):
    s=s.replace("’","'").replace("‘","'").replace("“",'"').replace("”",'"')
    return re.sub(r"[ \t\r]+"," ",s).strip()
train=open(O+"casual_train.txt","w"); ev=open(O+"casual_eval.txt","w")
seen=set(); n_tr=n_ev=0
def emit(line, force_eval=False):
    global n_tr,n_ev
    line=clean(line)
    if len(line)<3 or line in seen or len(line)>600: return
    seen.add(line)
    if force_eval or h(line)%50==0: ev.write(line+"\n"); n_ev+=1
    else: train.write(line+"\n"); n_tr+=1
for t in pq.read_table(D+"goemo_test.parquet",columns=["text"]).column("text").to_pylist(): emit(t,True)
for f in ["goemo_train","goemo_val"]:
    for t in pq.read_table(D+f+".parquet",columns=["text"]).column("text").to_pylist(): emit(t)
for c in pq.read_table(D+"hh_train.parquet",columns=["chosen"]).column("chosen").to_pylist():
    for m in re.finditer(r"Human: (.*?)(?=\n\nAssistant:|\Z)",c,re.S):
        for ln in m.group(1).split("\n"): emit(ln)
tb=pq.read_table(D+"oasst_train.parquet",columns=["text","role","lang"]).to_pylist()
for r in tb:
    if r["role"]=="prompter" and r["lang"]=="en":
        for ln in r["text"].split("\n"): emit(ln)
for r in pq.read_table(D+"persona_train.parquet",columns=["Best Generated Conversation"]).column(0).to_pylist():
    for ln in r.split("\n"):
        ln=re.sub(r"^User \d: ","",ln); emit(ln)
print("casual train",n_tr,"eval",n_ev)
if os.path.exists(D+"c4_0.parquet") and os.path.getsize(D+"c4_0.parquet")>3e8:
    w=open(O+"web_train.txt","w"); n=0
    pf=pq.ParquetFile(D+"c4_0.parquet")
    for b in pf.iter_batches(batch_size=2000,columns=["text"]):
        for t in b.column(0).to_pylist():
            for ln in t.split("\n"):
                ln=clean(ln)
                if len(ln)>20: w.write(ln+"\n")
            n+=1
        if n>=150000: break
    print("web docs",n)
