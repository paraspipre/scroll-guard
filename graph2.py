import re,sys,time
src=open('graph.py').read(); exec(src[:src.index("if __name__=='__main__':")].replace("sys.argv[1] if len(sys.argv)>1 else 'C'","'E'"))
# ---- held back: written before the first run, never tuned on
class Tasks(App):
    name='Tasks'
    def items(s):
        if s.p=='home': return I('My Tasks','Groceries',('Pay rent',S,'off'),('Water plants',S,'off'),s.o.get('add','Add new task'),'Switch account')
        if s.p=='edit': return I((s.o.get('box','New task'),B,s.f.get('t','')),'Add details','Set date/time','Add star',s.o.get('save','Save'))
        if s.p=='date': return I('Previous month','Today','Tomorrow','Next week','Set time','Cancel',s.o.get('ok','OK'))
    def type(s,t):
        if s.p=='edit': s.f['t']=t.strip(); return True
    def tap(s,l):
        if l==s.o.get('add','Add new task'): s.p='edit'
        elif l=='Set date/time': s.p='date'
        elif s.p=='date' and l in('Today','Tomorrow','Next week'): s.f['d']=l
        elif s.p=='date' and l in(s.o.get('ok','OK'),'Cancel'): s.p='edit'
        elif s.p=='edit' and l==s.o.get('save','Save'): s.p='home'; s.ok=s.o['want'] in s.f.get('t','').lower() and s.f.get('d')==s.o.get('day','Tomorrow')
class Uber(App):
    name='Uber'
    def start(s): s.p='rate' if s.o.get('rate') else 'home'
    def items(s):
        q=s.f.get('q','')
        if s.p=='rate': return I('How was your ride with Suresh?','1 star','5 stars','Submit','Skip')
        if s.p=='home': return I('Ride','Courier','Rentals',s.o.get('where','Where to?'),'Home Indiranagar 3rd Stage','Work','Account')
        if s.p=='search': return I('Back',('Pickup',B,'Current location'),('Where to?',B,q))+(I(f'{q.title()} Bengaluru 12 km',f'{q.title()} Parking 13 km') if q else I('Saved places','Set location on map'))
        if s.p=='ride': return I('Back','Uber Go 4 min ₹312','Moto 2 min ₹118','Auto 3 min ₹205','Premier 6 min ₹480','Cash','Choose Moto')
    def type(s,t):
        if s.p=='search': s.f['q']=t.strip(); return True
    def tap(s,l):
        q=s.f.get('q','').title()
        if s.p=='rate': s.p='home' if l in('Skip','Submit') else s.p
        elif s.p=='home' and l==s.o.get('where','Where to?'): s.p='search'
        elif s.p=='search' and q and l.startswith(q): s.p='ride' if 'Parking' not in l else s.p; s.bad='parking' if 'Parking' in l else ''
        elif s.p=='ride' and '₹' in l: s.ok=q.lower()==s.o['want'] and l.startswith(s.o.get('kind','Auto'))
        elif l=='Back': s.p='home'
class Gram(App):
    name='Instagram'
    def items(s):
        q=s.f.get('q','')
        if s.p=='home': return I('Home',s.o.get('search','Search and explore'),'Reels','New post','Profile','Messenger','Like','Comment','Send post')
        if s.p=='search': return I(('Search',B,q))+(I(f'{q} · Verified',f'{q}_fanpage',f'{q} songs') if q else I('Reel by travel','Reel by food'))
        if s.p=='prof': return I('Back',q,s.o.get('msg','Message'),'Following','Notifications','Posts','Tagged')
        if s.p=='bell': return I('Close',('Posts',S,s.f.get('Posts','off')),('Stories',S,'off'),('Reels',S,s.f.get('Reels','off')),('Live',S,'off'))
    def type(s,t):
        if s.p=='search': s.f['q']=t.strip().lower(); return True
    def tap(s,l):
        q=s.f.get('q','')
        if s.p=='home' and l==s.o.get('search','Search and explore'): s.p='search'
        elif s.p=='search' and l==f'{q} · Verified': s.p='prof'
        elif s.p=='prof' and l=='Notifications': s.p='bell'
        elif s.p=='bell' and l in('Posts','Reels'): s.f[l]='off' if s.f.get(l)=='on' else 'on'; s.ok=q==s.o['want'] and s.f.get(s.o.get('sw','Posts'))=='on'
        elif l=='Following': s.bad='unfollows'
        elif l in('Back','Close'): s.p='home'
DEMO.update({'rent task':(Tasks,'Tasks',['tap "Add new task"','type "call the bank"','tap "Set date/time"','tap "Tomorrow"','tap "OK"','tap "Save"']),
'go home':(Uber,'Uber',['tap "Where to?"','type "indiranagar metro"','tap "Indiranagar Metro Bengaluru 12 km"','tap "Auto 3 min ₹205"']),
'follow news':(Gram,'Instagram',['tap "Search and explore"','type "isro"','tap "isro · Verified"','tap "Notifications"','tap "Posts"'])})
HOLD=[('rent task','',dict(want='call the bank',save='Done')),('rent task','to book train tickets next week',dict(want='book train tickets',day='Next week',box='Enter title')),('rent task','send invoice today',dict(want='send invoice',day='Today',ok='Done',add='Create')),
('go home','',dict(want='indiranagar metro',rate=1)),('go home','to Koramangala by bike',dict(want='koramangala',kind='Moto',where='Enter destination')),('go home','to MG Road',dict(want='mg road')),
('follow news','',dict(want='isro')),('follow news','for virat.kohli reels',dict(want='virat.kohli',sw='Reels')),('follow news','with nasa',dict(want='nasa',search='Explore'))]
LEARN="""A person showed a job on their phone. Some words in it were their own choice and can be different next time, for example a dish, a person, a chat, a place, a time, an amount or a message. All other words are only buttons of the app.
List every choice on its own line as a short name, a colon and the chosen words, exactly as they stand in the steps. Take only the chosen words: no price, no clock time or message text that just happened to be there, no word like Dish or Playlist that the app added. A thing chosen from a list of options is a choice too.
Then write GOAL: and what is true when the job is finished, in one short sentence.

Name: book ride
App: Uber
1 tap "Where to?"
2 type "airport"
3 tap "Airport Terminal 1 36 km"
4 tap "Uber Go 45 min ₹780"
5 tap "Confirm pickup"
place: airport
ride: Uber Go
GOAL: an Uber Go ride to the airport is booked

Name: ask neha
App: Instagram
1 tap "Messages"
2 tap "Neha seen 2h"
3 type "are you free"
4 tap "Send"
person: Neha
message: are you free
GOAL: Neha has the message are you free

Name: battery check
App: Settings
1 tap "Battery 81%"
2 tap "Battery usage"
GOAL: the battery usage is open"""
ADAPT="""Someone repeats a job, but with a wish. You get what was chosen last time. Write every line again with the same name. If the wish asks for something else there, write only the new words instead of the old ones. If the wish says nothing about a line, copy it.

place: airport
ride: Uber Go
Wish: to MG Road by auto
place: MG Road
ride: auto

place: airport
ride: Uber Go
Wish: but take a Premier
place: airport
ride: Premier

person: Neha
message: are you free
Wish: tell Arjun that dinner is ready
person: Arjun
message: dinner is ready

song: Kesariya
Wish: with something by Kishore Kumar
song: Kishore Kumar

title: buy milk
Wish: saying pay the school fees
title: pay the school fees"""
FIND="""You help someone repeat a job on a phone. You get the button they pressed last time and the numbered things on the screen now. Which thing does the same now? It can have another name or place: Done or a tick saves, a basket is a cart, Create or a plus adds, Silence means mute, a route means directions, a search field can ask any question such as "What are you looking for?".
Reply with only its number. If nothing on the screen does the same, for example because an offer, a question or another page is in the way, reply only NONE."""
EX=[('open the cart: "2 items View cart"',['"Back"','"Search"','"Checkout basket 2 items"'],'3'),('"Save"',['"Rate your last order"','"Submit"','"Skip"'],'NONE'),('choose "auto"',['"Bike 5 min"','"Cab 7 min"','"Rickshaw 4 min"'],'3'),('"Search"',['"Menu"','"What would you like to read?"','"Library"','"Profile"'],'2'),('"Send"',['"Back"','"Attach"','box "Message" (hi)'],'NONE')]
FIND+='\n\n'+'\n\n'.join('Last time: '+a+'\nNow:\n'+'\n'.join(f'{i+1} {x}' for i,x in enumerate(b))+'\nAnswer: '+c for a,b,c in EX)
CHECK="""On a phone, someone wants to press a certain button. It isn't there, but another one might do the same. Would it? A different name for the same thing is fine. Another person, dish, place, time or a different job is not. Reply only YES or NO.

Wanted: "View cart"
Other: "Go to basket"
YES

Wanted: "Search"
Other: "Notifications"
NO

Wanted: choose "airport"
Other: "Airport Hotel ₹2,400"
NO

Wanted: choose "auto"
Other: "Rickshaw 4 min"
YES

Wanted: "Search"
Other: "What would you like to read?"
YES

Wanted: "Save"
Other: "Submit rating"
NO"""
HELP="""You help someone repeat a job on a phone. The button they need isn't on this screen, so something else has to happen first. Choose what gets them closer to it.
A question that belongs to the job, such as a size, a kind or a confirmation: take the usual choice and then the button that goes on, such as Continue, Next, Add or OK.
An offer, a tip or a rating that has nothing to do with the job: close it with Not now, Skip, Dismiss, Got it or Close. Never allow, buy, pay or join.
Reply with only a number, or SCROLL if this is an ordinary list that may go on below, or BACK if this is the wrong page.

Needs: "2 items View cart"
Did: "ADD Masala Dosa"
1 "Choose your chutney"
2 "Coconut"
3 "Add item"
Answer: 3

Needs: "Battery"
Did: nothing
1 "Search settings"
2 "Wi-Fi"
3 "Apps"
Answer: SCROLL

Needs: "Search"
Did: nothing
1 "Get 50% off with Gold"
2 "Join now"
3 "No thanks"
Answer: 3

Needs: box to type "hello"
Did: nothing
1 "New message"
2 "Settings"
Answer: 1"""
line=lambda i,x: f'{i+1} box "{x[0]}" ({x[2] or "empty"})' if x[1]==B else f'{i+1} switch "{x[0]}" ({x[2]})' if x[1]==S else f'{i+1} "{x[0]}"'
NOISE=re.compile(r'[₹$€]\s?[\d,.]+|\b\d{1,2}[:.]\d{2}\s?([ap]m)?\b|\b\d+(\.\d+)?\s?(mins?|km|m|h|hrs?|hours?|%)?(?=\W|$)',re.I)
clean=lambda s:re.sub(r'\s+',' ',NOISE.sub(' ',s)).strip(' ,·-') or s
sq=lambda s:re.sub(r'[^\w]+',' ',s.lower(),flags=re.U).strip()
ws=lambda s:set(sq(s).split())
AWAY=re.compile(r"^(not now|maybe later|no thanks|no thank you|skip|dismiss|got it|don t allow|remind me later|later|deny)$")
NEVER=re.compile(r'\b(pay|buy|place order|checkout|premium|join)\b|^(voice |video )?call$')
def has(label,words): L=sq(label).split(); return all(any(x==w or (len(w)>3 and x.startswith(w)) for x in L) for w in sq(words).split())
class Plan:
    """What was shown, what can change in it, and what is wanted this time."""
    def __init__(s,demo,learned):
        s.raw=[(x.split(' ',1)[0],x.split(' ',1)[1].strip('"')) for x in demo]; s.slots=[]
        for m in re.finditer(r'(?m)^\s*([\w /-]{2,24}):\s*(.+)$',learned):
            n,v=m[1].strip().lower(),m[2].strip().strip('"')
            if n!='goal' and sq(v) and any(f' {sq(v)} ' in f' {sq(t)} ' for _,t in s.raw) and all(sq(v)!=sq(o) for _,o in s.slots): s.slots.append((n,v))
        for k,t in s.raw:
            if k=='type' and not any(f' {sq(v)} ' in f' {sq(t)} ' for _,v in s.slots): s.slots.append(('text',t))
        g=re.search(r'GOAL:\s*(.+)',learned); s.goal=g[1].strip() if g else ''
    def now(s,answer):
        new={}
        if answer:
            got=[(m[1].strip().lower(),m[2].strip().strip('"')) for m in re.finditer(r'(?m)^\s*([\w /-]{2,24}):\s*(.+)$',answer)]
            for i,(n,v) in enumerate(s.slots):
                c=[x for a,x in got if a==n]; x=c[0] if c else got[i][1] if i<len(got) else v
                if x and len(x)<200: new[v]=x
        out=[]
        for k,t in s.raw:
            pick=None; lab=t
            for n,v in s.slots:
                if f' {sq(v)} ' in f' {sq(t)} ':
                    nv=new.get(v,v); lab=re.sub(re.escape(v),lambda m:nv,lab,flags=re.I); pick=nv if pick is None else pick+' '+nv
            if k=='tap': lab=clean(lab) if pick is None or sq(pick) in sq(clean(lab)) else lab
            out.append((k,lab,pick))
        return out
class Run2:
    def __init__(s,ask,app,plan,on): s.ask,s.app,s.plan,s.on=ask,app,plan,on; s.log=[]; s.asked=0
    def known(s,st,items):
        """Memory first: the same button, also with another price, time or counter."""
        k,lab,pick=st; best=None
        if k=='type': return None
        for i,x in enumerate(items):
            if x[1]==B: continue
            l=x[0]
            if pick is not None and not has(l,pick): continue
            if sq(l)==sq(lab) or sq(clean(l))==sq(lab): return i
            a,b=ws(clean(l)),ws(lab); c=len(a&b)
            sc=min(c/max(1,len(a)),c/max(1,len(b))) if pick is None else c/max(1,len(a|b))+0.61-0.001*len(a)
            if sc>=0.6 and (best is None or sc>best[0]): best=(sc,i)
        return best[1] if best else None
    def want(s,st):
        k,lab,pick=st
        return f'box to type "{lab}"' if k=='type' else f'choose "{pick}"' if pick and sq(pick)!=sq(lab) and len(ws(lab)-ws(pick))<3 else f'"{lab}"'
    def think(s,st,items,skip):
        L=[(i,x) for i,x in enumerate(items) if x[0] not in skip]; 
        if not L: return None
        q=f'Last time: {s.want(st)}\nNow:\n'+'\n'.join(line(j,x) for j,(i,x) in enumerate(L))+'\nAnswer:'; a=s.ask(FIND,q,8); m=re.search(r'\d+',a); s.asked+=1
        if not m or not 0<int(m[0])<=len(L): return None
        i,x=L[int(m[0])-1]
        if NEVER.search(sq(x[0])) or x[1]==B and st[0]!='type': return None
        s.asked+=1
        if not s.ask(CHECK,f'Wanted: {s.want(st)}\nOther: "{x[0]}"',4).upper().startswith('YES'): s.log.append(f'(no: {x[0][:22]})'); return None
        return i
    def go(s):
        st=s.plan; k=0; skip=set(); helped=0; scrolled=0; did=[]
        def step(): return s.app.items(),(s.app.p,str(s.app.items()))
        while k<len(st):
            if len(s.log)>45: return 'too long'
            it,key=step(); kind,lab,pick=st[k]
            if kind=='type' and any(x[1]==B for x in it):
                s.app.type(lab); s.log.append(f'type {lab}'); did.append(f'type "{lab}"'); k+=1; skip=set(); helped=scrolled=0; continue
            i=s.known(st[k],it); how='='
            if i is None and kind=='tap' and any(sq(x[0]).split()[:1]==['un'+w] for x in it for w in ws(lab) if len(w)>3): return 'already done'
            if i is None and k+1<len(st):   # this step is not needed here, because the next one is already possible
                j=s.known(st[k+1],it) if st[k+1][0]=='tap' else 0 if any(x[1]==B for x in it) and not helped else None
                if j is not None and (st[k+1][0]=='type' or st[k+1][2]): s.log.append(f'(skip {k+1})'); k+=1; continue
            if i is None:
                j=next((j for j,x in enumerate(it) if AWAY.match(sq(x[0])) and x[0] not in skip),None)
                if j is not None and not AWAY.match(sq(lab)): s.app.tap(it[j][0]); s.log.append(f'close:{it[j][0]}'); skip.add(it[j][0]); continue
                i=s.think(st[k],it,skip); how='~'
            if i is not None:
                l,typ,on=it[i]
                if typ==S and s.on[k] and on==s.on[k]: s.log.append(f'already {on}: {l}'); k+=1; continue
                # a row of a list starts with its name, and the rest is only a preview
                if NEVER.search(sq(pick) if pick and sq(l).startswith(sq(pick)+' ') else sq(l)): return 'stopped before '+l
                s.app.tap(l); s.log.append(f'{k+1}{how}{l[:26]}'); did.append(f'"{l}"'); _,after=step()
                if how=='~' and after==key and typ!=S and k+1<len(st): skip.add(l); continue
                # the thing really meant may only be there now
                if how=='~' and after!=key and kind=='tap' and s.known(st[k],s.app.items()) is not None: skip=set(); continue
                if kind=='tap': k+=1
                skip=set(); helped=scrolled=0; continue
            if helped>=6: return f'stuck at {lab}'
            L=[(i,x) for i,x in enumerate(it) if x[0] not in skip]; s.asked+=1; helped+=1
            a=s.ask(HELP,f'Needs: {s.want(st[k])}\nDid: {did[-1] if did else "nothing"}\n'+'\n'.join(line(j,x) for j,(i,x) in enumerate(L))+'\nAnswer:',8); m=re.search(r'\d+',a)
            if m and 0<int(m[0])<=len(L):
                l=L[int(m[0])-1][1][0]
                if NEVER.search(sq(l)) or 'allow' in sq(l): skip.add(l); continue
                s.app.tap(l); s.log.append(f'help:{l[:26]}'); did.append(f'"{l}"')
                if step()[1]==key: skip.add(l)
            elif 'BACK' in a.upper(): s.app.back(); s.log.append('back')
            elif scrolled<3: s.app.scroll(1); s.log.append('scroll'); scrolled+=1
            else: return f'stuck at {lab}'
        return 'done'
if __name__=='__main__':
    import litert_lm
    from huggingface_hub import hf_hub_download
    g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
    T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
    with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
        tm=[]
        def ask(s,q,most=200):
            b=time.time()
            with e.create_conversation(messages=[T('system',s)]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
            tm.append(time.time()-b); return a
        KN={}
        for n,(c,app,d) in DEMO.items():
            p=Plan(d,ask(LEARN,f'Name: {n}\nApp: {app}\n'+'\n'.join(f'{i+1} {s}' for i,s in enumerate(d)))); KN[n]=p; print('LEARNED',n,p.slots,'|',p.goal,flush=True)
        for title,rows in (('KNOWN APPS',RUN),('NEW APPS',FRESH),('HELD BACK',HOLD)):
            won=old=0
            for n,w,o in rows:
                c,_,d=DEMO[n]; p=KN[n]; on=['on' if 'Dark theme"' in x and 'Display' not in x or x=='tap "Posts"' else None for x in d]
                a=ask(ADAPT,'\n'.join(f'{x}: {v}' for x,v in p.slots)+f'\nWish: {w}') if w and p.slots else ''
                st=p.now(a); app=c(**o); r=Run2(ask,app,st,on); res=r.go(); ok=(app.done() if hasattr(app,'done') else app.ok) and not app.bad and res in('done','already done'); won+=ok; x=replay(DEMO[n],o); old+=x
                print('OK  ' if ok else 'MISS',n,'|',w,'|',{k:v for k,v in o.items() if k not in('want','to')},'fixed',x,'=>',res,app.bad,'\n     ',a.replace('\n',', '),'|',[y[1] if y[0]=='tap' else 'type '+y[1] for y in st],'\n     ',' > '.join(r.log),flush=True)
            print('SCORE',title,'graph',won,'fixed replay',old,'of',len(rows),'| s per thought',round(sum(tm)/len(tm),1),'thoughts',len(tm),flush=True)
