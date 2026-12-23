import re,math,time,urllib.parse,litert_lm
from huggingface_hub import hf_hub_download
from playwright.sync_api import sync_playwright
Q=["the best time to visit Coorg","is creatine safe to take every day","how to remove coffee stains from a white shirt","which phone has the best camera under 30000 rupees","what is the notice period rule in India for IT companies","how do solar panels work"]
SKIP=('youtube.com','facebook.com','instagram.com','reddit.com','quora.com','pinterest.com','amazon.in','flipkart.com','linkedin.com','x.com','brave.com')
TEXT="""()=>{var b='';document.querySelectorAll('article,main,[role=main]').forEach(e=>{var t=e.innerText||'';if(t.length>b.length)b=t});var a=document.body.innerText||'';return (b.length>600?b:a).slice(0,40000)}"""
LINKS="""()=>Array.from(document.querySelectorAll('a[href]')).map(a=>[(a.innerText||'').trim().replace(/\\s+/g,' ').slice(0,200),a.href]).filter(x=>x[0].length>12).slice(0,120)"""
sq=lambda s: re.sub(r'[^\w]+',' ',s.lower()).strip()
FILL=set('the and for what which how when where who why are was does did can with from that this best good much many'.split())
def lines(t):
    out=[]
    for l in t.split('\n'):
        l=re.sub(r'\s+',' ',l.strip())
        if len(l)>25 and l not in out: out+= [l[i:i+500] for i in range(0,len(l),500)] if len(l)>500 else [l]
    return out
def take(sc,limit):
    sc.sort(key=lambda x:-x[2]); n=0; r=[]
    for i,l,s in sc:
        n+=len(l)+1
        if n>limit: break
        r.append((i,l))
    return '\n'.join(l for _,l in sorted(r))
def v1(t,q,limit=2800):
    w={x[:6] for x in sq(q).split() if len(x)>2 and x not in FILL}
    return take([(i,l,sum(x in sq(l) for x in w)*3+(.7 if re.search(r'\d',l) else 0)+(.6 if i<12 else 0)-(2 if not any(x in sq(l) for x in w) else 0)) for i,l in enumerate(lines(t))],limit)
STOP=set('the a an and for what which how when where who why are is was does did do can to of in on with from that this take has i my it'.split())
def v2(t,q,limit=2200):
    L=lines(t); S=[sq(l) for l in L]; w=[x for x in sq(q).split() if x not in STOP and len(x)>1]; N=len(L) or 1
    idf={x:math.log(1+N/(1+sum(x[:6] in s for s in S))) for x in w}
    pairs=[' '.join(p) for p in zip(sq(q).split(),sq(q).split()[1:])]
    sc=[]
    for i,(l,s) in enumerate(zip(L,S)):
        x=sum(v for k,v in idf.items() if k[:6] in s)+1.2*sum(p in s for p in pairs)+(.5 if re.search(r'\d',l) else 0)+(.4 if i<12 else 0)-(.8 if len(l)<45 else 0)
        sc.append([i,l,x])
    # A heading that fits lifts the lines right below it.
    b=[c[2] for c in sc]
    for i,c in enumerate(sc):
        if i and len(L[i-1])<90: c[2]+=.5*max(0,b[i-1])
    return take([tuple(c) for c in sc],limit)
N1="""You read one web page to help answer a question. Write at most three short facts from the page that help to answer it, one per line. Copy numbers, names and dates exactly as the page has them. Use only the page and add nothing you know yourself. If the page doesn't help, write only NOTHING.
Question: """
N2="""You read one web page to help answer a question. Write the page's own answer to the question first, then at most two more facts that help. One fact per line, each a full sentence with the exact months, numbers and names from the page. Use only the page and add nothing you know yourself. If the page doesn't help, write only NOTHING."""
C1=re.search(r'^C="""(.*?)"""',open('missions.py').read(),re.S|re.M)[1]
C2="""You write the final answer to a question from numbered notes. Each note comes from a different web page. First say in one sentence what most notes agree on, with the exact months, numbers and names. Then add one or two sentences with the most useful details or where the notes disagree. After each statement write the numbers of all notes that support it, like [1][3]. Use only the notes. At most four short sentences, no list."""
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
data={}
with sync_playwright() as p:
    b=p.chromium.launch(); c=b.new_context(**p.devices['Pixel 7'],locale='en-IN')
    for q in Q:
        g=c.new_page(); got=[]
        try:
            g.goto('https://search.brave.com/search?q='+urllib.parse.quote(q),timeout=30000,wait_until='domcontentloaded'); g.wait_for_timeout(2500); seen=set()
            for t,h in g.evaluate(LINKS):
                m=re.search(r'https?://([\w.-]+\.[a-z]{2,})',t); s=(m[1] if m else '').replace('www.','')
                if '/go/' not in h or not s or s in seen or any(s.endswith(x) for x in SKIP): continue
                seen.add(s); got.append((s,h))
        except Exception as e: print('SEARCH',q,str(e)[:100])
        pages=[]
        for s,h in got[:7]:
            if len(pages)==3: break
            g=c.new_page()
            try: g.goto(h,timeout=20000,wait_until='domcontentloaded'); g.wait_for_timeout(2000); t=g.evaluate(TEXT)
            except Exception as e: continue
            if len(t)>600: pages.append((s,t))
            g.close()
        data[q]=pages; print(q,[(s,len(t)) for s,t in pages],flush=True)
G=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
with litert_lm.Engine(G,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
    def ask(s,q):
        b=time.time()
        with e.create_conversation(messages=[T('system',s)]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
        return a,time.time()-b
    for q,pages in data.items():
        print('\n#',q)
        for name in ('old','new'):
            notes=[]; tm=0
            for s,t in pages:
                a,d=ask(N1+q,v1(t,q)) if name=='old' else ask(N2,f'Question: {q}\n\nPage:\n{v2(t,q)}\n\nQuestion again: {q}\nFacts:')
                tm+=d; a=re.sub(r'\s*\n+\s*',' ',a.replace('**','')); a=re.sub(r'(^| )[*-] ',' ',a).strip()
                if 'NOTHING' not in a: notes.append(a)
                print('  ',name,s,'|',a[:420],flush=True)
            body='\n'.join(f'{i+1} {n}' for i,n in enumerate(notes))
            a,d=ask(C1+q,body) if name=='old' else ask(C2,f'Notes:\n{body}\n\nQuestion: {q}\nAnswer:')
            print(' ',name.upper(),f'[{tm+d:.0f}s]',a.replace('\n',' '),flush=True)
