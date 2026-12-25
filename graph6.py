import re,sys,time
src=open('graph4.py').read(); exec(src[:src.rindex("if __name__=='__main__':")])
# ---- three more apps, written before this version ran for the first time
class Show(App):
    name='BookMyShow'
    def items(s):
        if s.p=='home': return I(s.o.get('search','Search for movies'),'Bengaluru','Kantara 3 UA 9.1','Dune Messiah UA 8.8','Love Letter U 7.9','Offers','Profile')
        if s.p=='film': return I('Back',s.f['m'],s.o.get('book','Book tickets'),'Trailer','Reviews 12K')
        if s.p=='date': return I('Back',('Sat 26',S,'on'),('Sun 27',S,'off'),('Mon 28',S,'off'),'PVR Forum Mall 10:30 am','INOX Garuda 1:15 pm','Cinepolis Orion 7:40 pm')
        if s.p=='seats': return I('How many seats?','1','2','3','4','5',s.o.get('go','Select seats'))
    def tap(s,l):
        if s.p=='home' and l.startswith(('Kantara','Dune','Love')): s.p='film'; s.f['m']=l.split(' U')[0]
        elif s.p=='film' and l==s.o.get('book','Book tickets'): s.p='date'
        elif s.p=='date' and l[:3] in('Sat','Sun','Mon'): s.f['d']=l
        elif s.p=='date' and l.startswith(('PVR','INOX','Cine')): s.p='seats'; s.f['h']=l
        elif s.p=='seats' and l.isdigit(): s.f['n']=l
        elif s.p=='seats' and l==s.o.get('go','Select seats'): s.ok=s.o['want'] in s.f['m'].lower() and s.f.get('n')==s.o.get('n','2') and s.f['h'].startswith(s.o.get('hall','PVR'))
        elif l=='Back': s.p='home'
class Post(App):
    name='Gmail'
    def items(s):
        if s.p=='home': return I('Open menu','Search in mail','Swiggy Your order 9:30','Asha Notes from call 8:11',s.o.get('new','Compose'))
        if s.p=='edit': return I('Close','Attach',s.o.get('send','Send'),('To',B,s.f.get('to','')),('Subject',B,s.f.get('sub','')))
    def type(s,t):
        if s.p=='edit':
            if not s.f.get('to'): s.f['to']=t.strip()
            else: s.f['sub']=t.strip()
            return True
    def tap(s,l):
        if l==s.o.get('new','Compose'): s.p='edit'
        elif l=='Close': s.p='home'
        elif s.p=='edit' and l==s.o.get('send','Send'): s.ok=s.o['to'] in s.f.get('to','').lower() and s.o['want'] in s.f.get('sub','').lower(); s.bad='' if s.ok else 'wrong mail'
class Yt(App):
    name='YouTube'
    def items(s):
        q=s.f.get('q','')
        if s.p=='home': return I('Home','Shorts',s.o.get('search','Search'),'Subscriptions','Lofi mix 2 hours','Cricket highlights')
        if s.p=='search': return I('Back',('Search YouTube',B,q),*([f'{q} · full course',f'{q} in 10 minutes'] if q else ['python tutorial','news']))
        if s.p=='list': return I('Back',f'{q} for beginners 4 hours',f'{q} crash course 1 hour','Filters')
        if s.p=='play': return I('Pause','Like','Dislike','Share',s.o.get('save','Save'),'Download','Subscribe')
        if s.p=='lists': return I('Save video to',('Watch later',S,s.f.get('Watch later','off')),('Study',S,s.f.get('Study','off')),('Music',S,s.f.get('Music','off')),'New playlist','Done')
    def type(s,t):
        if s.p=='search': s.f['q']=t.strip().lower(); s.p='list'; return True
    def tap(s,l):
        if s.p=='home' and l==s.o.get('search','Search'): s.p='search'
        elif s.p=='list' and s.f['q'] in l: s.p='play'
        elif s.p=='play' and l==s.o.get('save','Save'): s.p='lists'
        elif s.p=='lists' and l in('Watch later','Study','Music'): s.f[l]='on' if s.f.get(l)!='on' else 'off'; s.ok=s.f['q']==s.o['want'] and s.f.get(s.o.get('list','Study'))=='on'
        elif l=='Back': s.p='home'
DEMO.update({'movie night':(Show,'BookMyShow',['tap "Kantara 3 UA 9.1"','tap "Book tickets"','tap "PVR Forum Mall 10:30 am"','tap "2"','tap "Select seats"']),
'mail asha':(Post,'Gmail',['tap "Compose"','type "asha@work.com"','type "report is ready"','tap "Send"']),
'study list':(Yt,'YouTube',['tap "Search"','type "statistics"','tap "statistics for beginners 4 hours"','tap "Save"','tap "Study"'])})
ROW.update({'Kantara 3 UA 9.1':'Kantara 3|UA|9.1','PVR Forum Mall 10:30 am':'PVR Forum Mall|10:30 am','statistics for beginners 4 hours':'statistics for beginners|4 hours'})
LAST=[('movie night','',dict(want='kantara')),('movie night','but Dune Messiah for 4 people',dict(want='dune',n='4')),('movie night','at INOX with 3 seats',dict(want='kantara',n='3',hall='INOX',go='Continue')),('movie night','for Love Letter',dict(want='love letter',book='Buy tickets now')),
('mail asha','',dict(to='asha@work.com',want='report is ready')),('mail asha','saying I am on leave tomorrow',dict(to='asha@work.com',want='i am on leave tomorrow',new='New mail')),('mail asha','to ravi@work.com saying lunch at one',dict(to='ravi@work.com',want='lunch at one',send='Send mail')),
('study list','',dict(want='statistics')),('study list','with linear algebra',dict(want='linear algebra',save='Add to playlist')),('study list','for jazz piano in Music',dict(want='jazz piano',list='Music'))]
NUM={'one':'1','two':'2','three':'3','four':'4','five':'5','six':'6','seven':'7','eight':'8','nine':'9','ten':'10'}
nq=lambda s:' '.join(NUM.get(w,w) for w in sq(s).split())
def switches(D):
    a=D[0](**{'want':'','to':''}); out=[]
    for n,s in enumerate(D[2]):
        k,w=s.split(' ',1); w=w.strip('"')
        if k=='type': a.type(w); continue
        for _ in range(3):
            if any(x[0]==w for x in a.items()): break
            a.scroll(1)
        it=a.items(); me=next(x for x in it if x[0]==w)
        if me[1]==S and sum(x[1]==S for x in it)>1: out.append(n)
        a.tap(w)
    return out
light=lambda t:re.sub(r'\s+',' ',re.sub(r'[₹$€]\s?[\d,.]+|\b\d{1,2}[:.]\d{2}\s?([ap]m)?\b|\b\d+\s?(mins?|km)\b',' ',t,flags=re.I)).strip(' ,·-') or t
def others(D):
    """What else could be pressed when each step was shown."""
    a=D[0](**{'want':'','to':''}); out=[]
    for s in D[2]:
        k,w=s.split(' ',1); w=w.strip('"')
        if k=='type': out.append([]); a.type(w); continue
        for _ in range(3):
            if any(x[0]==w for x in a.items()): break
            a.scroll(1)
        L=[x[0] for x in a.items() if x[1]!=B]; i=L.index(w); near=sorted((j for j in range(len(L)) if j!=i),key=lambda j:abs(j-i))[:6]; out.append([title(L[j]) if L[j] in ROW else light(L[j]) for j in sorted(near)]); a.tap(w)
    return out
def told(d,oth):
    out=[]
    for i,(x,o) in enumerate(zip(d,oth)):
        k,t=x.split(' ',1); t=t.strip('"'); p=ROW.get(t,t).split('|'); out.append(f'{i+1} {k} "{p[0]}"'+(f' ({", ".join(p[1:])})' if len(p)>1 else '')+(f'; beside it: {", ".join(o[:4])}' if o else ''))
    return '\n'.join(out)
LEARN="""You get a job that a person did on their phone, step by step. Some steps are their own choice and can be different next time: a person, a chat, a dish, a place, a ride, a day, a number, a length of time, an option out of several, or words they typed. All other steps are buttons of the app, which are the same every time.
What stands beside a step helps: if the things beside it are of the same kind, such as other days, other people or other options, then the step is a choice. If they are different functions, such as Back, Share or Settings, it is a button.
Reply with one line for every step: its number, then either the word button, or what kind of thing was chosen, a colon and the chosen words. What stands in brackets is only shown on the same row, so leave it out.
Last, write GOAL: and what is true when the job is finished, in one short sentence."""
LX=[('Name: book ride\nApp: Uber\n1 tap "Where to?"; beside it: Ride, Courier, Account\n2 type "airport"\n3 tap "Airport Terminal 1" (Devanahalli, 36 km); beside it: Back, Airport Hotel, Airport Road\n4 tap "Uber Go" (45 min, ₹780); beside it: Moto, Auto, Premier\n5 tap "Confirm pickup"; beside it: Back, Change','1 button\n2 place: airport\n3 place: Airport Terminal 1\n4 ride: Uber Go\n5 button\nGOAL: an Uber Go ride to the airport is booked'),
('Name: ask neha\nApp: Telegram\n1 tap "Neha Sharma" (see you there, 2h); beside it: Search, Karan, Family\n2 type "are you free"\n3 tap "Send message"; beside it: Attach, Emoji','1 person: Neha Sharma\n2 message: are you free\n3 button\nGOAL: Neha Sharma has the message are you free'),
('Name: battery check\nApp: Settings\n1 tap "Battery" (81%, 2 days left); beside it: Apps, Storage, Sound\n2 tap "Battery usage"; beside it: Battery saver, Battery health','1 button\n2 button\nGOAL: the battery usage is open'),
('Name: table for dinner\nApp: Zomato\n1 tap "Dining"; beside it: Delivery, Money, Profile\n2 tap "Toit Brewpub" (4.6, Indiranagar); beside it: Truffles, Glens\n3 tap "Book a table"; beside it: Menu, Photos, Call\n4 tap "4 guests"; beside it: 3 guests, 5 guests\n5 tap "Saturday" (14 Nov); beside it: Friday, Sunday\n6 tap "Continue"; beside it: Back','1 button\n2 restaurant: Toit Brewpub\n3 button\n4 guests: 4 guests\n5 day: Saturday\n6 button\nGOAL: a table for 4 guests at Toit Brewpub on Saturday is ready to book'),
('Name: slow video\nApp: YouTube\n1 tap "Settings"; beside it: Captions, Cast\n2 tap "Playback speed" (Normal); beside it: Quality, Loop video\n3 tap "1.5x"; beside it: 1.25x, 2x, Normal\n4 tap "OK"; beside it: Cancel','1 button\n2 button\n3 speed: 1.5x\n4 button\nGOAL: the video plays at 1.5x')]
WHICH="""A person repeats a job with a wish. You get the numbered lines of what will be chosen now, and some words of the wish that are not used yet. To which line do these words belong? Reply with only the number of the line, or NONE if they mean nothing for the job."""
WX=[('1 person: Neha Sharma\n2 message: dinner is ready\nWish: tell Arjun that dinner is ready\nNot used yet: Arjun','1'),('1 person: Neha Sharma\n2 message: late today\nWish: saying I am very late today\nNot used yet: I am very','2'),('1 place: MG Road\n2 ride: Uber Go\nWish: to MG Road quickly by auto\nNot used yet: auto','2'),('1 song: kesariya\nWish: play it now my friend\nNot used yet: now my friend','NONE'),('1 restaurant: Toit Brewpub\n2 guests: 4 guests\n3 day: Saturday\nWish: at Toit on Sunday\nNot used yet: Sunday','3')]
SMALL=set('with but for to at by on of in the a an this time instead please that saying say tell and make it do play use take choose using from via as only now again message send put called go get order book watch'.split())
FIELD=re.compile(r'^(search|where|enter|type|add|new|create|compose|write|find|start)\b')
DAYS='today|tomorrow|tonight|yesterday|this week|next week|this weekend|next month|(mon|tues?|wed(nes)?|thu(rs)?|fri|sat(ur)?|sun)(day)?'
ONE=[('day',re.compile(rf'^({DAYS})( \d+)?$')),('number',re.compile(r'^\d+$')),('time',re.compile(r'^\d+ (min(ute)?s?|h(ou)?rs?|days?|weeks?|months?|years?)$'))]
NAMES={'riya','amit','arjun','neha','papa','mummy','asha'}
class Plan5(Plan4):
    def __init__(s,name,app,demo,learned,oth,switches=()):
        # what the words themselves and the things beside them already say
        L=learned.split('GOAL'); given={int(m[1]):m[0] for m in re.finditer(r'(?m)^\s*(\d+)\b.*$',L[0])}
        for i,x in enumerate(demo):
            k,t=x.split(' ',1); t=title(t.strip('"'))
            if k!='tap': continue
            if FIELD.match(sq(t)) or t.endswith('?') or not oth[i]: given[i+1]=f'{i+1} button'; continue
            kind=next((n for n,rx in ONE if rx.match(sq(t)) and any(rx.match(sq(o)) for o in oth[i])),'option' if i in switches else None)
            if kind and ':' not in given.get(i+1,''): given[i+1]=f'{i+1} {kind}: {t}'
        learned='\n'.join(given[i] for i in sorted(given))+'\nGOAL'+(L[1] if len(L)>1 else ': ')
        super().__init__(name,app,demo,learned); s.oth=oth
        s.typed=[any(p and p[0]==i and k=='type' for (k,_),p in zip(s.raw,s.part)) for i in range(len(s.slots))]
    def options(s,i): return [x for (k,t),p,o in zip(s.raw,s.part,s.oth) if p and p[0]==i and k=='tap' and not s.typed[i] for x in o if len(sq(x))>1 or sq(x).isdigit()]
    def settle(s,new,wish,ask):
        """Puts words of the wish where they belong, if the first answer missed or mixed them."""
        old=s.slots; new=list(new); notes=[]
        has_=lambda b,v:any(set(nq(v).split())<=set(nq(x).split()) for x in s.options(b))
        for a in range(len(new)):           # INOX is no film, it stood beside the cinema
            if s.typed[a] or nq(new[a])==nq(old[a]) or has_(a,new[a]): continue
            b=next((b for b in range(len(new)) if b!=a and not s.typed[b] and nq(new[b])==nq(old[b]) and has_(b,new[a])),None)
            if b is not None: new[b]=new[a]; new[a]=old[a]; notes.append(f'{new[b]} belongs to {s.kinds[b]}')
        who=next((i for i,k in enumerate(s.kinds) if re.search('person|chat|contact|friend|name|group',k) and not s.typed[i]),None)
        if who is not None and nq(new[who])==nq(old[who]):   # a name from the contacts
            for w in wish.split():
                if sq(w) in NAMES and sq(w) not in sq(old[who]).split():
                    new[who]=w; notes.append(f'contact {w}')
                    for a in range(len(new)):
                        if a!=who and sq(new[a]).split()[:1]==[sq(w)]: new[a]=' '.join(new[a].split()[1:]) or old[a]
                    break
        for b in range(len(new)):           # "send invoice today": today is an option of another choice
            if s.typed[b] or nq(new[b])!=nq(old[b]): continue
            for x in sorted(s.options(b),key=len,reverse=True):
                if len(nq(x))<2 and not nq(x).isdigit() or f' {nq(x)} ' not in f' {nq(wish)} ': continue
                for a in range(len(new)):
                    if a!=b and s.typed[a] and f' {nq(x)} ' in f' {nq(new[a])} ' and nq(new[a])!=nq(x):
                        ww=new[a].split(); n=len(nq(x).split())
                        for i in range(len(ww)-n+1):
                            if nq(' '.join(ww[i:i+n]))==nq(x):
                                rest=ww[:i]+ww[i+n:]
                                while rest and sq(rest[-1]) in('for','in','on','by','at','to'): rest.pop()
                                new[a]=' '.join(rest); break
                new[b]=x; notes.append(f'option {x}'); break
        # an option that was never seen as a choice
        for i,((k,t),p,o) in enumerate(zip(s.raw,s.part,s.oth)):
            if k!='tap' or p: continue
            x=next((x for x in sorted(o,key=len,reverse=True) if (len(nq(x))>3 or nq(x).isdigit()) and f' {nq(x)} ' in f' {nq(wish)} ' and not any(f' {nq(x)} ' in f' {nq(v)} ' for v in new)),None)
            if x: s.slots=s.slots+[title(t)]; s.kinds=s.kinds+['option']; s.typed=s.typed+[False]; s.part=s.part[:i]+[(len(s.slots)-1,title(t))]+s.part[i+1:]; new.append(x); old=s.slots; notes.append(f'new choice {x}')
        W0=wish.split(); used=[False]*len(W0)
        for v in new:
            n=len(v.split())
            for i in range(len(W0)-n+1):
                if nq(' '.join(W0[i:i+n]))==nq(v):
                    for j in range(i,i+n): used[j]=True
        runs=[]; cur=[]
        for i,w in enumerate(W0+['']):
            if i<len(W0) and not used[i] and (sq(w) not in SMALL or cur): cur.append(i)
            else:
                while cur and sq(W0[cur[-1]]) in SMALL: cur.pop()
                if cur: runs.append(cur)
                cur=[]
        for run in runs:
            words=' '.join(W0[i] for i in run)
            if all(sq(w) in SMALL for w in words.split()): continue
            a=ask(WHICH,'\n'.join(f'{i+1} {k}: {v}' for i,(k,v) in enumerate(zip(s.kinds,new)))+f'\nWish: {wish}\nNot used yet: {words}',6); m=re.search(r'\d+',a); notes.append(f'{words} -> {a}')
            if not m or not 0<int(m[0])<=len(new): continue
            i=int(m[0])-1
            if nq(new[i])==nq(old[i]) and not nq(old[i]).isdigit(): new[i]=words
            elif s.typed[i]:                             # the words stand next to what is already there
                v=new[i].split(); at=next((j for j in range(len(W0)-len(v)+1) if nq(' '.join(W0[j:j+len(v)]))==nq(new[i])),None)
                if at is not None: lo,hi=min(run[0],at),max(run[-1]+1,at+len(v)); new[i]=' '.join(W0[lo:hi])
        return new,notes
    def steps(s,new):
        out=[]
        for (k,t),p in zip(s.raw,s.part):
            if k=='type': out.append((k,new[p[0]],new[p[0]])); continue
            lab=t if p is None else re.sub(re.escape(p[1]),lambda m:new[p[0]],t,flags=re.I)
            out.append((k,clean(lab) if p is None or sq(new[p[0]]) in sq(clean(lab)) else lab,new[p[0]] if p else None))
        return out
import copy
if __name__=='__main__':
    import litert_lm
    from huggingface_hub import hf_hub_download
    g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
    T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
    EXS={LEARN:LX,ADAPT:AX,FIND:FX,CHECK:CX,HELP:HX,WHICH:WX}
    with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
        tm=[]
        def ask(s,q,most=200):
            b=time.time()
            with e.create_conversation(messages=[T('system',s)]+[T(r,t) for a,c in EXS[s] for r,t in (('user',a),('model',c))]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
            tm.append(time.time()-b); return a
        KN={}
        for n,(c,app,d) in DEMO.items():
            oth=others(DEMO[n]); p=Plan5(n,app,d,ask(LEARN,f'Name: {n}\nApp: {app}\n'+told(d,oth)),oth,switches(DEMO[n])); KN[n]=p; print('LEARNED',n,list(zip(p.kinds,p.slots)),'|',p.goal,flush=True)
        for t,rows in (('KNOWN APPS',RUN),('NEW APPS',FRESH),('HELD BACK',HOLD),('NEVER SEEN',LAST)):
            won=old=0
            for n,w,o in rows:
                c,_,d=DEMO[n]; p=copy.deepcopy(KN[n]); on=['on' if 'Dark theme"' in x and 'Display' not in x or x in('tap "Posts"','tap "Study"') else None for x in d]
                a=ask(ADAPT,p.ask(w)) if w and p.slots else ''; _,new=p.now(a,w); first=list(new); notes=[]
                if w: new,notes=p.settle(new,w,ask)
                app=c(**o); r=Run4(ask,app,p.steps(new),on,shown(DEMO[n])); res=r.go(); ok=(app.done() if hasattr(app,'done') else app.ok) and not app.bad and res in('done','already done'); won+=ok; x=replay(DEMO[n],o); old+=x
                print('OK  ' if ok else 'MISS',n,'|',w,'|',{k:v for k,v in o.items() if k not in('want','to')},'fixed',x,'=>',res,app.bad,'\n     ',first,'' if new==first else new,notes or '','\n     ',' > '.join(r.log),flush=True)
            print('SCORE',t,'graph',won,'fixed replay',old,'of',len(rows),'| s per thought',round(sum(tm)/len(tm),1),'thoughts',len(tm),flush=True)
