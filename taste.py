import time,resource,re,subprocess,sys,inspect,numpy as np,litert_lm,importlib.metadata as md
from huggingface_hub import hf_hub_download
print('version',md.version('litert-lm-api')); print(inspect.signature(litert_lm.EmbeddingEngine.compute_embedding),inspect.signature(litert_lm.EmbeddingEngine.compute_embedding_batch))
# He likes learning, tech, cooking, travel in India, fitness form. He dislikes gossip, pranks, luxury flexing, rage, relationship drama.
LIKE="""Python decorators explained in 60 seconds|How I built an app with on-device AI|Easy paneer butter masala at home|Hidden waterfall near Coorg you must visit|Fix your squat form with this cue|What is RAG in machine learning|Budget trip to Spiti valley, full plan|3 stretches for back pain after work|How UPI actually works behind the scenes|Dosa batter ka perfect ratio|SQL window functions made simple|Best mechanical keyboard under 5000|One pan egg curry for bachelors|Why Indian trains are painted blue|How to negotiate your salary politely|Trekking checklist for beginners|Android Studio tips nobody tells you|History of Hampi in 2 minutes|Home workout no equipment|Raspberry Pi weather station project""".split('|')
DIS="""Actress spotted with mystery man at airport|Prank on my girlfriend gone wrong|My new Lamborghini at age 21|Saas bahu ki ladai part 5|Girls be like when boyfriend comes|Rate my outfit from 1 to 10|Crying in the car storytime|This politician exposed, share fast|Couple goals in Maldives|He cheated on me, watch till end|Rich vs poor boyfriend|Star kid ka birthday party inside video|Funny dance challenge with bhabhi|My luxury morning routine in Dubai|Angry customer destroys shop|Ex ko jealous kaise kare|Bigg Boss fight highlights|Unboxing 5 lakh rupee bag|Desi memes compilation|Reaction to viral crying boy""".split('|')
NEW=[("Kubernetes in simple words",1),("Ghar pe banao crispy masala dosa",1),("Deadlift mistakes that hurt your back",1),("Weekend trip from Bangalore under 3000 rupees",1),("How transformers work, visually",1),("Bike maintenance tips before a long ride",1),("Excel shortcut jo aapka time bachaega",1),("Old temples of Karnataka documentary",1),("Beginner guide to investing in index funds",1),("Rajma chawal recipe, hostel style",1),("Git rebase vs merge",1),("Meghalaya living root bridges walk",1),("Interview me yeh sawal zaroor aata hai",1),("Build your own drone at home",1),("5 minute mobility routine",1),
("Hero ki wife airport par gusse me",0),("Extreme prank on dad, he cried",0),("My 2 crore watch collection",0),("Boyfriend caught red handed",0),("Bhabhi ka viral dance",0),("They are hiding this from you, share before deleted",0),("Private jet me breakfast",0),("Celebrity couple breakup, full story",0),("Sasu maa ka drama part 12",0),("Try not to laugh challenge",0),("Influencer fight at party",0),("What my husband bought me this week",0),("Single ladke ye video na dekhe",0),("Shocking reaction of public",0),("GRWM for a rich friend's wedding",0)]
def report(n,s): 
    p=[int(x>0) for x in s]; ok=sum(a==b for a,(_,b) in zip(p,NEW)); fp=[t for a,(t,b) in zip(p,NEW) if a and not b]; fn=[t for a,(t,b) in zip(p,NEW) if b and not a]
    print('SCORE',n,ok,len(NEW),'good posts wrongly skipped',len(fn),fn,'| junk kept',len(fp),fp,flush=True)
W=lambda t:set(w for w in re.findall(r'[a-z]+',t.lower()) if len(w)>3)
L,D=[set().union(*[W(t) for t in x]) for x in (LIKE,DIS)]
report('keyword overlap (ties count as keep)',[len(W(t)&L)-len(W(t)&D)+.5 for t,_ in NEW])
p=hf_hub_download('litert-community/embeddinggemma-2-text-270m-litert-lm','embeddinggemma-2-text-270m.litertlm',revision='9be6e8b90982095dc05c2bd162e4b954ee4dbac7')
t0=time.time(); e=litert_lm.EmbeddingEngine(p,backend=litert_lm.Backend.CPU()); print('load s',round(time.time()-t0,1))
def emb(t):
    for f in (lambda:e.compute_embedding(t),lambda:e.compute_embedding([t]),lambda:e.compute_embedding([litert_lm.Content.Text(t)]),lambda:e.compute_embedding([{'type':'text','text':t}])):
        try: r=f(); break
        except Exception as x: err=x
    else: raise err
    v=np.array(getattr(r,'embedding',r),dtype='float32').reshape(-1); return v/np.linalg.norm(v)
for pre in ('','task: classification | query: '):
    b=time.time(); A=np.stack([emb(pre+t) for t in LIKE]); B=np.stack([emb(pre+t) for t in DIS]); N=np.stack([emb(pre+t) for t,_ in NEW]); dt=(time.time()-b)/70
    print('PREFIX',repr(pre),'dims',A.shape[1],'ms per caption',round(dt*1000))
    report('centroid',N@(A.mean(0)-B.mean(0)))
    report('5 nearest',[np.sort(A@n)[-5:].mean()-np.sort(B@n)[-5:].mean() for n in N])
    for k in (5,10):
        s=np.mean([[np.sort(A[i::20//k][:k]@n)[-3:].mean()-np.sort(B[i::20//k][:k]@n)[-3:].mean()>0 for n in N] for i in range(20//k)],0); acc=np.mean([[((np.sort(A[i::20//k][:k]@n)[-3:].mean()-np.sort(B[i::20//k][:k]@n)[-3:].mean())>0)==b for n,(_,b) in zip(N,NEW)] for i in range(20//k)]); print('  with only',k,'likes and',k,'dislikes: accuracy',round(float(acc),2))
print('peak MB',resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024)
