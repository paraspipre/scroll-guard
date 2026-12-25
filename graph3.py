import re,sys,time
VAR=sys.argv[1] if len(sys.argv)>1 else 'F'
src=open('graph2.py').read(); exec(src[:src.rindex("if __name__=='__main__':")])
VAR=sys.argv[1] if len(sys.argv)>1 else 'F'
LEARN="""You get a job that a person did on their phone, step by step. For every tap, decide what it was.
If the tapped words are a button or a field of the app, which is there for everyone, write: button
If the person picked one thing out of several, such as a chat, a person, a dish, a place, a ride, a day, an amount or an option, write only the name of that thing, without prices, times or message text that happened to stand beside it.
Reply with one line for every tap, with the number of the step. Last, write GOAL: and what is true when the job is finished, in one short sentence."""
LX=[('Name: book ride\nApp: Uber\n1 tap "Where to?"\n2 type "airport"\n3 tap "Airport Terminal 1 36 km"\n4 tap "Uber Go 45 min ₹780"\n5 tap "Confirm pickup"','1 button\n3 Airport\n4 Uber Go\n5 button\nGOAL: an Uber Go ride to the airport is booked'),
('Name: ask neha\nApp: Telegram\n1 tap "Neha Sharma see you there 2h"\n2 type "are you free"\n3 tap "Send message"','1 Neha Sharma\n3 button\nGOAL: Neha Sharma has the message are you free'),
('Name: battery check\nApp: Settings\n1 tap "Battery 81%"\n2 tap "Battery usage"','1 button\n2 button\nGOAL: the battery usage is open'),
('Name: table for dinner\nApp: Zomato\n1 tap "Dining"\n2 tap "Toit Brewpub 4.6 Indiranagar"\n3 tap "Book a table"\n4 tap "4 guests"\n5 tap "Saturday 14"\n6 tap "Continue"','1 button\n2 Toit Brewpub\n3 button\n4 4 guests\n5 Saturday\n6 button\nGOAL: a table for 4 guests at Toit Brewpub on Saturday is ready to book')]
ADAPT="""A person repeats a job with a wish. You get the numbered things they chose last time, and the wish. Reply with every number and what to choose this time. Where the wish names something else, write the new words from the wish, without small words like with, to, by, but or this time. Where the wish says nothing, repeat the old words."""
AX=[('Job: book ride, Uber\n1 airport\n2 Uber Go\nWish: to MG Road by auto','1 MG Road\n2 auto'),('Job: book ride, Uber\n1 airport\n2 Uber Go\nWish: but take a Premier this time','1 airport\n2 Premier'),
('Job: ask neha, Telegram\n1 Neha Sharma\n2 are you free\nWish: tell Arjun that dinner is ready','1 Arjun\n2 dinner is ready'),('Job: ask neha, Telegram\n1 Neha Sharma\n2 are you free\nWish: saying call me back','1 Neha Sharma\n2 call me back'),
('Job: party song, YouTube\n1 kesariya\nWish: but something by Kishore Kumar','1 Kishore Kumar'),('Job: table for dinner, Zomato\n1 Toit Brewpub\n2 4 guests\n3 Saturday\nWish: for 6 people on Sunday','1 Toit Brewpub\n2 6 guests\n3 Sunday')]
FIND="""You help someone repeat a job on a phone. You get the button they pressed last time and the numbered things on the screen now. Which thing does the same now? It can have another name or place.
Reply with only its number. If nothing on the screen does the same, for example because an offer, a question or another page is in the way, reply only NONE."""
Q=lambda a,b:'Last time: '+a+'\nNow:\n'+'\n'.join(f'{i+1} {x}' for i,x in enumerate(b))
FX=[(Q('"2 items View cart"',['"Back"','"Search"','"Checkout basket 2 items"']),'3'),(Q('"Search for books"',['"Menu"','"Bestsellers"','"What would you like to read?"','"Library"','"Fiction"']),'3'),(Q('"Search for books"',['"Rate your last order"','"5 stars"','"Submit"']),'NONE'),
(Q('"Save"',['"Close"','box "Title" (trip)','"Done"']),'3'),(Q('choose "auto"',['"Bike 5 min"','"Cab 7 min"','"Rickshaw 4 min"']),'3'),(Q('"Send"',['"Back"','"Attach"','box "Message" (hi)']),'NONE'),(Q('"New post"',['"Home"','"Search"','"Create"','"Profile"']),'3'),(Q('"Alerts"',['"Profile"','"Notifications"','"Help"']),'2')]
CHECK="""On a phone, someone wants a certain button. It isn't there, but another one might do the same job. Would it? A different name for the same thing is fine. Another person, dish, place, time or a different job is not. Reply only YES or NO."""
C=lambda a,b:f'Wanted: {a}\nOther: "{b}"'
CX=[(C('"View cart"','Checkout basket'),'YES'),(C('"Search"','Notifications'),'NO'),(C('"Search for books"','What would you like to read?'),'YES'),(C('"Search for books"','Fiction'),'NO'),(C('choose "airport"','Airport Hotel ₹2,400'),'NO'),(C('choose "auto"','Rickshaw 4 min'),'YES'),(C('"Save"','Done'),'YES'),(C('"Save"','Submit rating'),'NO'),(C('"New post"','Create'),'YES'),(C('"New post"','Posts'),'NO')]
HELP="""You help someone repeat a job on a phone. The button they need isn't on this screen, so something else has to happen first. Choose what gets them closer to it.
A question that belongs to the job, such as a size, a kind or a confirmation: take the usual choice and then the button that goes on, such as Continue, Next, Add or OK.
An offer, a tip or a rating that has nothing to do with the job: close it. Never allow, buy, pay or join.
Reply with only a number, or SCROLL if this is an ordinary list that may go on below, or BACK if this is the wrong page."""
H=lambda a,d,b:f'Needs: {a}\nDid: {d}\n'+'\n'.join(f'{i+1} {x}' for i,x in enumerate(b))
HX=[(H('"2 items View cart"','"ADD Masala Dosa"',['"Choose your chutney"','"Coconut"','"Add item"']),'3'),(H('"Battery"','nothing',['"Search settings"','"Wi-Fi"','"Apps"']),'SCROLL'),(H('"Search"','nothing',['"Get 50% off with Gold"','"Join now"','"No thanks"']),'3'),(H('box to type "hello"','"New"',['"Message"','"Group"','"Cancel"']),'1'),(H('"Chats"','"Settings"',['"Account"','"Privacy"','"Help"']),'BACK')]
class Plan3:
    def __init__(s,name,app,demo,learned):
        s.head=f'Job: {name}, {app}'; s.raw=[(x.split(' ',1)[0],x.split(' ',1)[1].strip('"')) for x in demo]; s.part=[None]*len(s.raw); s.slots=[]
        got={int(m[1]):m[2].strip().strip('"') for m in re.finditer(r'(?m)^\s*(\d+)[.:)]?\s+(.+)$',learned.split('GOAL')[0])}
        def slot(v):
            for i,o in enumerate(s.slots):
                if sq(o)==sq(v): return i
            s.slots.append(v); return len(s.slots)-1
        for i,(k,t) in enumerate(s.raw):
            if k=='type': s.part[i]=(slot(t),t)
        for i,(k,t) in enumerate(s.raw):
            if k!='tap': continue
            # what was typed and then picked from the results is one choice
            hit=next((j for j,v in enumerate(s.slots) if len(sq(v))>2 and f' {sq(v)} ' in f' {sq(t)} '),None)
            if hit is not None: s.part[i]=(hit,s.slots[hit]); continue
            v=got.get(i+1,'button')
            if sq(v)!='button' and sq(v) and f' {sq(v)} ' in f' {sq(t)} ': s.part[i]=(slot(v),v)
        # in the order of the job
        order=[]; [order.append(p[0]) for p in s.part if p and p[0] not in order]; m={o:i for i,o in enumerate(order)}; s.slots=[s.slots[o] for o in order]; s.part=[(m[p[0]],p[1]) if p else None for p in s.part]
        g=re.search(r'GOAL:\s*(.+)',learned); s.goal=g[1].strip() if g else ''
    def ask(s,w): return s.head+'\n'+'\n'.join(f'{i+1} {v}' for i,v in enumerate(s.slots))+f'\nWish: {w}'
    def now(s,answer,wish=''):
        new=list(s.slots)
        for m in re.finditer(r'(?m)^\s*(\d+)[.:)]?\s+(.+)$',answer or ''):
            i=int(m[1])-1; v=m[2].strip().strip('"')
            if 0<=i<len(new) and sq(v): new[i]=v
        if wish and len(new)==1 and sq(new[0])==sq(s.slots[0]):
            new[0]=re.sub(r'^((with|but|for|to|at|saying|say|that|play|by|on|of|make it|this time|instead)\b\s*)+|\s*(this time|instead|please)$','',wish,flags=re.I).strip() or new[0]
        out=[]
        for (k,t),p in zip(s.raw,s.part):
            if k=='type': out.append((k,new[p[0]],new[p[0]])); continue
            lab=t if p is None else re.sub(re.escape(p[1]),lambda m:new[p[0]],t,flags=re.I)
            out.append((k,clean(lab) if p is None or sq(new[p[0]]) in sq(clean(lab)) else lab,new[p[0]] if p else None))
        return out,new
class Run3(Run2):
    def __init__(s,ask,app,plan,on,down): super().__init__(ask,app,plan,on); s.down=down
    def go(s):
        st=s.plan; k=0; skip=set(); helped=0; scrolled=0; did=[]; first=None
        def look(): return s.app.items(),(s.app.p,str(s.app.items()))
        boxes=lambda it:{x[0] for x in it if x[1]==B}
        while k<len(st):
            if len(s.log)>45: return 'too long'
            it,key=look(); kind,lab,pick=st[k]; nxt=st[k+1] if k+1<len(st) else None
            if first is None: first=boxes(it)
            if kind=='type' and boxes(it):
                s.app.type(lab); s.log.append(f'type {lab}'); did.append(f'type "{lab}"'); k+=1; skip=set(); helped=scrolled=0; first=None; continue
            i=s.known(st[k],it); how='='
            if i is None and kind=='tap' and any(sq(x[0]).split()[:1]==['un'+w] for x in it for w in ws(lab) if len(w)>3): return 'already done'
            if i is None and pick is None and nxt:
                if (nxt[0]=='type' and boxes(it)-first) or (nxt[0]=='tap' and nxt[2] and s.known(nxt,it) is not None): s.log.append(f'(skip {k+1})'); k+=1; first=None; continue
            if i is None:
                j=next((j for j,x in enumerate(it) if AWAY.match(sq(x[0])) and x[0] not in skip),None)
                if j is not None and not AWAY.match(sq(lab)): s.app.tap(it[j][0]); s.log.append(f'close:{it[j][0]}'); skip.add(it[j][0]); continue
                if s.down[k] and scrolled<4 and not helped:
                    s.app.scroll(1); scrolled+=1; s.log.append('scroll')
                    if look()[1]!=key or scrolled<2: continue
                    scrolled=9
                i=s.think(st[k],it,skip); how='~'
                if i is None and pick is None and nxt and nxt[0]=='type' and boxes(it): s.log.append(f'(skip {k+1})'); k+=1; first=None; continue
            if i is not None:
                l,typ,on=it[i]
                if typ==S and s.on[k] and on==s.on[k]: s.log.append(f'already {on}: {l}'); k+=1; first=None; continue
                if NEVER.search(sq(pick) if pick and sq(l).startswith(sq(pick)+' ') else sq(l)): return 'stopped before '+l
                s.app.tap(l); s.log.append(f'{k+1}{how}{l[:26]}'); did.append(f'"{l}"'); now,after=look()
                if how=='~' and after==key and typ!=S and nxt: skip.add(l); continue
                if how=='~' and after!=key and kind=='tap' and s.known(st[k],now) is not None: skip=set(); continue
                if kind=='tap': k+=1; first=None
                skip=set(); helped=scrolled=0; continue
            if helped>=6: return f'stuck at {lab}'
            L=[(i,x) for i,x in enumerate(it) if x[0] not in skip]; helped+=1
            a=s.ask(HELP,H(s.want(st[k]),did[-1] if did else 'nothing',[line(j,x).split(' ',1)[1] for j,(i,x) in enumerate(L)]),8); m=re.search(r'\d+',a)
            if m and 0<int(m[0])<=len(L):
                l=L[int(m[0])-1][1][0]
                if NEVER.search(sq(l)) or 'allow' in sq(l): skip.add(l); continue
                s.app.tap(l); s.log.append(f'help:{l[:26]}'); did.append(f'"{l}"')
                if look()[1]==key: skip.add(l)
            elif 'BACK' in a.upper(): s.app.back(); s.log.append('back')
            elif scrolled<3: s.app.scroll(1); s.log.append('scroll'); scrolled+=1
            else: return f'stuck at {lab}'
        return 'done'
def shown(D):
    """Which steps needed scrolling when the job was shown."""
    a=D[0](**{'want':'','to':''}); out=[]
    for s in D[2]:
        k,w=s.split(' ',1); w=w.strip('"'); d=False
        if k=='type': a.type(w)
        else:
            for _ in range(2):
                if any(x[0]==w for x in a.items()): break
                a.scroll(1); d=True
            a.tap(w)
        out.append(d)
    return out
if __name__=='__main__':
    import litert_lm
    from huggingface_hub import hf_hub_download
    g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
    T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
    EXS={LEARN:LX,ADAPT:AX,FIND:FX,CHECK:CX,HELP:HX}
    with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
        tm=[]
        def ask(s,q,most=200):
            b=time.time(); q=q.replace('\nAnswer:','')
            with e.create_conversation(messages=[T('system',s)]+[T(r,t) for a,c in EXS[s] for r,t in (('user',a),('model',c))]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
            tm.append(time.time()-b); return a
        KN={}
        for n,(c,app,d) in DEMO.items():
            p=Plan3(n,app,d,ask(LEARN,f'Name: {n}\nApp: {app}\n'+'\n'.join(f'{i+1} {s}' for i,s in enumerate(d)))); KN[n]=p; print('LEARNED',n,p.slots,'|',p.goal,flush=True)
        for title,rows in (('KNOWN APPS',RUN),('NEW APPS',FRESH),('HELD BACK',HOLD)):
            won=old=0
            for n,w,o in rows:
                c,_,d=DEMO[n]; p=KN[n]; on=['on' if 'Dark theme"' in x and 'Display' not in x or x=='tap "Posts"' else None for x in d]
                a=ask(ADAPT,p.ask(w)) if w and p.slots else ''
                st,new=p.now(a,w); app=c(**o); r=Run3(ask,app,st,on,shown(DEMO[n])); res=r.go(); ok=(app.done() if hasattr(app,'done') else app.ok) and not app.bad and res in('done','already done'); won+=ok; x=replay(DEMO[n],o); old+=x
                print('OK  ' if ok else 'MISS',n,'|',w,'|',{k:v for k,v in o.items() if k not in('want','to')},'fixed',x,'=>',res,app.bad,'\n     ',new,'\n     ',' > '.join(r.log),flush=True)
            print('SCORE',title,'graph',won,'fixed replay',old,'of',len(rows),'| s per thought',round(sum(tm)/len(tm),1),'thoughts',len(tm),flush=True)
