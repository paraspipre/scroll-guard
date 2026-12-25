import re,sys,time
src=open('graph3.py').read(); exec(src[:src.rindex("if __name__=='__main__':")])
# Android reports the texts of a row one by one, so the title is known
ROW={'Kadai Paneer Dish':'Kadai Paneer|Dish','1 item ₹290 View cart':'1 item|₹290|View cart','Cricket Group Amit: when? 9:01':'Cricket Group|Amit: when?|9:01','Display Dark theme, font size':'Display|Dark theme, font size','Morning Ragas Playlist':'Morning Ragas|Playlist','Manyata Tech Park Bengaluru, Karnataka':'Manyata Tech Park|Bengaluru, Karnataka','Two-wheeler 19 min':'Two-wheeler|19 min','Papa Reached? 8:02':'Papa|Reached?|8:02','Indiranagar Metro Bengaluru 12 km':'Indiranagar Metro|Bengaluru|12 km','Auto 3 min ₹205':'Auto|3 min|₹205'}
title=lambda t:ROW.get(t,t).split('|')[0]
def told(d):
    out=[]
    for i,x in enumerate(d):
        k,t=x.split(' ',1); t=t.strip('"'); p=ROW.get(t,t).split('|'); out.append(f'{i+1} {k} "{p[0]}"'+(f' ({", ".join(p[1:])})' if len(p)>1 else ''))
    return '\n'.join(out)
LEARN="""You get a job that a person did on their phone, step by step. Some steps are their own choice and can be different next time: a person, a chat, a dish, a place, a ride, a day, a number of people, an option from a list, or words they typed. All other steps are buttons of the app, which are the same every time.
Reply with one line for every step: its number, then either the word button, or what kind of thing was chosen, a colon and the chosen words. What stands in brackets is only shown beside it, so leave it out.
Last, write GOAL: and what is true when the job is finished, in one short sentence."""
LX=[('Name: book ride\nApp: Uber\n1 tap "Where to?"\n2 type "airport"\n3 tap "Airport Terminal 1" (Devanahalli, 36 km)\n4 tap "Uber Go" (45 min, ₹780)\n5 tap "Confirm pickup"','1 button\n2 place: airport\n3 place: Airport Terminal 1\n4 ride: Uber Go\n5 button\nGOAL: an Uber Go ride to the airport is booked'),
('Name: ask neha\nApp: Telegram\n1 tap "Neha Sharma" (see you there, 2h)\n2 type "are you free"\n3 tap "Send message"','1 person: Neha Sharma\n2 message: are you free\n3 button\nGOAL: Neha Sharma has the message are you free'),
('Name: battery check\nApp: Settings\n1 tap "Battery" (81%, 2 days left)\n2 tap "Battery usage"','1 button\n2 button\nGOAL: the battery usage is open'),
('Name: table for dinner\nApp: Zomato\n1 tap "Dining"\n2 tap "Toit Brewpub" (4.6, Indiranagar)\n3 tap "Book a table"\n4 tap "4 guests"\n5 tap "Saturday" (14 Nov)\n6 tap "3 selected" (Continue)','1 button\n2 restaurant: Toit Brewpub\n3 button\n4 guests: 4 guests\n5 day: Saturday\n6 button\nGOAL: a table for 4 guests at Toit Brewpub on Saturday is ready to book'),
('Name: slow video\nApp: YouTube\n1 tap "Settings"\n2 tap "Playback speed" (Normal)\n3 tap "1.5x"\n4 tap "OK"','1 button\n2 button\n3 speed: 1.5x\n4 button\nGOAL: the video plays at 1.5x')]
ADAPT="""A person repeats a job with a wish. You get what they chose last time, and the wish. Reply with every numbered line again. Where the wish names something else of that kind, write only the new words from the wish, without small words like with, to, by, but or this time. Where the wish says nothing about it, repeat the old words. A wish can change several lines."""
AX=[('Job: book ride, Uber\n1 place: airport\n2 ride: Uber Go\nWish: to MG Road by auto','1 place: MG Road\n2 ride: auto'),('Job: book ride, Uber\n1 place: airport\n2 ride: Uber Go\nWish: but take a Premier this time','1 place: airport\n2 ride: Premier'),
('Job: ask neha, Telegram\n1 person: Neha Sharma\n2 message: are you free\nWish: tell Arjun that dinner is ready','1 person: Arjun\n2 message: dinner is ready'),('Job: ask neha, Telegram\n1 person: Neha Sharma\n2 message: are you free\nWish: saying call me back','1 person: Neha Sharma\n2 message: call me back'),
('Job: party song, YouTube\n1 song: kesariya\nWish: but something by Kishore Kumar','1 song: Kishore Kumar'),('Job: table for dinner, Zomato\n1 restaurant: Toit Brewpub\n2 guests: 4 guests\n3 day: Saturday\nWish: for 6 people on Sunday','1 restaurant: Toit Brewpub\n2 guests: 6 guests\n3 day: Sunday'),
('Job: meeting note, Calendar\n1 title: call with Asha\n2 day: Today\nWish: dentist on Friday','1 title: dentist\n2 day: Friday')]
class Plan4(Plan3):
    def __init__(s,name,app,demo,learned):
        s.head=f'Job: {name}, {app}'; s.raw=[(x.split(' ',1)[0],x.split(' ',1)[1].strip('"')) for x in demo]; s.part=[None]*len(s.raw); s.slots=[]; s.kinds=[]
        got={int(m[1]):(m[2].strip().lower(),m[3].strip().strip('"')) for m in re.finditer(r'(?m)^\s*(\d+)[.)]?\s+([\w -]{2,20}):\s*(.+)$',learned.split('GOAL')[0])}
        def slot(v,kind):
            for i,o in enumerate(s.slots):
                if sq(o)==sq(v): return i
            s.slots.append(v); s.kinds.append(kind); return len(s.slots)-1
        for i,(k,t) in enumerate(s.raw):
            if k=='type': s.part[i]=(slot(t,got.get(i+1,('text',''))[0]),t)
        for i,(k,t) in enumerate(s.raw):
            if k!='tap': continue
            hit=next((j for j,v in enumerate(s.slots) if len(sq(v))>2 and f' {sq(v)} ' in f' {sq(t)} '),None)
            if hit is not None: s.part[i]=(hit,s.slots[hit]); continue
            if i+1 not in got: continue
            kind,v=got[i+1]
            if sq(v) not in sq(title(t)) or not sq(v): v=title(t)
            if re.match(r'^\d+ (items?|selected)$',sq(v)): continue
            s.part[i]=(slot(v,kind),v)
        order=[]; [order.append(p[0]) for p in s.part if p and p[0] not in order]; m={o:i for i,o in enumerate(order)}; s.slots=[s.slots[o] for o in order]; s.kinds=[s.kinds[o] for o in order]; s.part=[(m[p[0]],p[1]) if p else None for p in s.part]
        g=re.search(r'GOAL:\s*(.+)',learned); s.goal=g[1].strip() if g else ''
    def ask(s,w): return s.head+'\n'+'\n'.join(f'{i+1} {k}: {v}' for i,(k,v) in enumerate(zip(s.kinds,s.slots)))+f'\nWish: {w}'
    def now(s,answer,wish=''): return super().now(re.sub(r'(?m)^(\s*\d+)[.)]?\s+[\w -]{2,20}:\s*',r'\1 ',answer or ''),wish)
class Run4(Run3):
    def known(s,st,items):
        i=super().known(st,items)
        if i is None and st[0]=='tap' and st[2] is None:   # a row whose details changed
            for p,q in ROW.items():
                if sq(clean(p))==sq(st[1]): t=sq(q.split('|')[0]); return next((j for j,x in enumerate(items) if x[1]!=B and len(t)>3 and (sq(x[0])==t or sq(x[0]).startswith(t+' '))),None)
        return i
    def think(s,st,items,skip):
        no=set()
        for _ in range(3):   # the checker sends a wrong choice back
            L=[(i,x) for i,x in enumerate(items) if x[0] not in skip and x[0] not in no]
            if not L: return None
            a=s.ask(FIND,Q(s.want(st),[line(j,x).split(' ',1)[1] for j,(i,x) in enumerate(L)]),8); m=re.search(r'\d+',a)
            if not m or not 0<int(m[0])<=len(L): return None
            i,x=L[int(m[0])-1]
            if not NEVER.search(sq(x[0])) and (x[1]!=B or st[0]=='type') and s.right(st,x[0]): return i
            s.log.append(f'(no: {x[0][:22]})'); no.add(x[0])
        return None
    def right(s,st,label): return s.ask(CHECK,C(s.want(st),label),4).upper().startswith('YES')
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
                if how=='~' and after==key and typ!=S and nxt and not pick: skip.add(l); continue
                if how=='~' and after!=key and kind=='tap' and s.known(st[k],now) is not None: skip=set(); continue
                if kind=='tap': k+=1; first=None
                skip=set(); helped=scrolled=0; continue
            if helped>=6: return f'stuck at {lab}'
            L=[(i,x) for i,x in enumerate(it) if x[0] not in skip]; helped+=1
            a=s.ask(HELP,H(s.want(st[k]),did[-1] if did else 'nothing',[line(j,x).split(' ',1)[1] for j,(i,x) in enumerate(L)]),8); m=re.search(r'\d+',a)
            if m and 0<int(m[0])<=len(L):
                l=L[int(m[0])-1][1][0]
                if NEVER.search(sq(l)) or 'allow' in sq(l): skip.add(l); continue
                it_is=kind=='tap' and L[int(m[0])-1][1][1]!=B and s.right(st[k],l)
                s.app.tap(l); s.log.append(f'help:{l[:26]}'+('=done' if it_is else '')); did.append(f'"{l}"'); now,after=look()
                if after==key: skip.add(l)
                if it_is and s.known(st[k],now) is None and (after!=key or pick): k+=1; first=None; skip=set(); helped=scrolled=0
            elif 'BACK' in a.upper(): s.app.back(); s.log.append('back')
            elif scrolled<3: s.app.scroll(1); s.log.append('scroll'); scrolled+=1
            else: return f'stuck at {lab}'
        return 'done'
if __name__=='__main__':
    import litert_lm
    from huggingface_hub import hf_hub_download
    g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
    T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
    EXS={LEARN:LX,ADAPT:AX,FIND:FX,CHECK:CX,HELP:HX}
    with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
        tm=[]
        def ask(s,q,most=200):
            b=time.time()
            with e.create_conversation(messages=[T('system',s)]+[T(r,t) for a,c in EXS[s] for r,t in (('user',a),('model',c))]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
            tm.append(time.time()-b); return a
        KN={}
        for n,(c,app,d) in DEMO.items():
            p=Plan4(n,app,d,ask(LEARN,f'Name: {n}\nApp: {app}\n'+told(d))); KN[n]=p; print('LEARNED',n,list(zip(p.kinds,p.slots)),'|',p.goal,flush=True)
        for t,rows in (('KNOWN APPS',RUN),('NEW APPS',FRESH),('HELD BACK',HOLD)):
            won=old=0
            for n,w,o in rows:
                c,_,d=DEMO[n]; p=KN[n]; on=['on' if 'Dark theme"' in x and 'Display' not in x or x=='tap "Posts"' else None for x in d]
                a=ask(ADAPT,p.ask(w)) if w and p.slots else ''
                st,new=p.now(a,w); app=c(**o); r=Run4(ask,app,st,on,shown(DEMO[n])); res=r.go(); ok=(app.done() if hasattr(app,'done') else app.ok) and not app.bad and res in('done','already done'); won+=ok; x=replay(DEMO[n],o); old+=x
                print('OK  ' if ok else 'MISS',n,'|',w,'|',{k:v for k,v in o.items() if k not in('want','to')},'fixed',x,'=>',res,app.bad,'\n     ',new,'\n     ',' > '.join(r.log),flush=True)
            print('SCORE',t,'graph',won,'fixed replay',old,'of',len(rows),'| s per thought',round(sum(tm)/len(tm),1),'thoughts',len(tm),flush=True)
