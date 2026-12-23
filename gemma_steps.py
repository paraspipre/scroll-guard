import time,re,resource,litert_lm
from huggingface_hub import hf_hub_download
from screens import STEPS
src=open('chat.py').read(); ns={}; i=src.index('A="""You use'); exec(src[i:src.index('STEPS=[',i)],ns)
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
empty=set('the a an to on in of for and my me turn set open group that this it with from at is app please make put send show go off change'.split())
words=lambda s:[w for w in re.sub(r'[^a-z0-9]+',' ',s.lower()).split() if len(w)>2 and w not in empty]
def fix(n,goal,items,done):
    want=set(words(goal)); sh=lambda l:len(set(words(l))&want); lab=items[n][0]
    if sh(lab)==0:
        b=[(i,sh(x[0])) for i,x in enumerate(items) if x[2]!='box' and not any(x[0].startswith(d) for d in done)]; b=[x for x in b if x[1]>0]
        if b:
            t=max(x[1] for x in b); top=[x for x in b if x[1]==t]
            if len(top)==1: return top[0][0]
    return 'done' if any(lab.startswith(d) for d in done) else n
raw=fixed=0; b0=time.time()
with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
    for goal,done,fn,want in STEPS:
        s=fn(); L=[(f'{i+1} box "{l}" ({st or "empty"})' if k=='box' else f'{i+1} switch "{l}" ({st})' if k=='switch' else f'{i+1} "{l}"') for i,(l,b,k,st) in enumerate(s.items)]
        q=f"Goal: {goal}\nDone: {', '.join(done)}\nApp: {s.app}\n"+'\n'.join(L)+"\nNext:"
        with e.create_conversation(messages=[T('system',ns['A']+'\n\n'+ns['EX'])]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip().split('\n')[0]
        m=re.match(r'(?:tap )?(\d+)\b',a,re.I); p=[d[4:] for d in done if d.startswith('tap ')]
        def res(v): return s.items[v][0] if isinstance(v,int) else v
        if m and 0<int(m[1])<=len(s.items): r1=res(int(m[1])-1); r2=res(fix(int(m[1])-1,goal,s.items,p))
        elif a.lower().startswith('type'): r1=r2='type:'+re.sub(r'^type\s+(\d+\s+)?','',a,flags=re.I).strip('"')
        else: r1=r2=a.lower()
        if done[-1]=='tap Send': r2='done'
        f=lambda r:any(r.lower().startswith(w.lower()) for w in want); raw+=f(r1); fixed+=f(r2)
        print('OK  ' if f(r1) else 'MISS',('' if f(r2) else 'STILL WRONG AFTER CHECKS'),goal,'|',done[-1],'->',r1,'=>',r2,'' if f(r1) else want,flush=True)
print('SCORE Gemma list raw',raw,'with app checks',fixed,len(STEPS),'avg s',round((time.time()-b0)/len(STEPS),1),'peak MB',resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024)
