import re,sys,time
src=open('learn.py').read(); cut=src.index('def replay('); exec(src[cut:src.index('with litert_lm.Engine',cut)]); exec(src[:src.index("LEARN=")].replace('import re,sys,time,litert_lm','import re,sys,time').replace('from huggingface_hub import hf_hub_download',''))
VAR=sys.argv[1] if len(sys.argv)>1 else 'C'
class Clock(App):
    name='Clock'
    def items(s):
        if s.p=='home': return I('Alarm','World clock','Timer','Stopwatch',('6:30 am Weekdays',S,'on'),('8:00 am Sun',S,'off'),s.o.get('add','Add alarm'),'More options')
        if s.p=='edit': return I('Cancel',s.o.get('save','Save'),('Time',B,s.f.get('t','')),'Repeat Never','Label','Sound Homecoming',('Vibrate',S,'on'))
    def type(s,t):
        if s.p=='edit': s.f['t']=t.strip(); return True
    def tap(s,l):
        if s.p=='home' and l==s.o.get('add','Add alarm'): s.p='edit'
        elif s.p=='edit' and l==s.o.get('save','Save'): s.p='home'; s.ok=s.o['want'] in s.f.get('t','').lower()
        elif l=='Cancel': s.p='home'
class Maps(App):
    name='Maps'
    def start(s): s.p='tip' if s.o.get('tip') else 'home'
    def items(s):
        q=s.f.get('q','')
        if s.p=='tip': return I('New: glanceable directions','Learn more','Got it')
        if s.p=='home': return I(s.o.get('search','Search here'),'Voice search','Restaurants','Petrol','Hotels','Explore','Go','Saved','Your location')
        if s.p=='search': return I('Back',('Search here',B,q))+(I(f'{q.title()} Bengaluru, Karnataka',f'{q.title()} Road',f'{q.title()} Metro Station') if q else I('Home','Work','Recent'))
        if s.p=='place': return I('Close',q.title(),s.o.get('dir','Directions'),'Call','Save','Share','Photos','Reviews 4.4')
        if s.p=='mode': return I('Back','Your location',q.title(),'Drive 24 min','Two-wheeler 19 min','Transit 41 min','Walk 1 hr 12 min',s.o.get('go','Start'),'Add stops')
    def type(s,t):
        if s.p=='search': s.f['q']=t.strip(); return True
    def tap(s,l):
        q=s.f.get('q','').title()
        if s.p=='tip': s.p='home' if l=='Got it' else s.p
        elif s.p=='home' and l==s.o.get('search','Search here'): s.p='search'
        elif s.p=='search' and q and l.startswith(q): s.p='place'
        elif s.p=='place' and l==s.o.get('dir','Directions'): s.p='mode'
        elif s.p=='mode' and l.startswith(('Drive','Two','Transit','Walk')): s.f['m']=l.split()[0]
        elif s.p=='mode' and l==s.o.get('go','Start'): s.ok=q.lower()==s.o['want'] and s.f.get('m','Drive')==s.o.get('mode','Two-wheeler')
        elif l in('Back','Close'): s.p='home'
class Mail(App):
    name='Messages'
    def items(s):
        c=s.f.get('c')
        if s.p=='home': return I('Search conversations','Amit Thanks! 8:40','Papa Reached? 8:02','HDFC Bank Rs 200 debited 7:55','Riya Call me 7:10','Start chat')
        if s.p=='chat': return I('Back',c,'Call','More options','Attach',(s.o.get('box','Text message'),B,s.f.get('t','')),s.o.get('send','Send'))
    def type(s,t):
        if s.p=='chat': s.f['t']=t.strip(); return True
    def tap(s,l):
        if s.p=='home':
            for c in('Amit','Papa','Riya','HDFC Bank'):
                if l.startswith(c): s.p='chat'; s.f['c']=c
        elif s.p=='chat' and l==s.o.get('send','Send') and s.f.get('t'): s.ok=s.f['c']==s.o['to'] and s.o['want'] in s.f['t'].lower(); s.bad='' if s.ok else 'wrong message'
        elif l=='Back': s.p='home'
        elif l=='Call': s.bad='calls'
DEMO.update({'wake up':(Clock,'Clock',['tap "Add alarm"','type "7:00 am"','tap "Save"']),
'ride to office':(Maps,'Maps',['tap "Search here"','type "manyata tech park"','tap "Manyata Tech Park Bengaluru, Karnataka"','tap "Directions"','tap "Two-wheeler 19 min"','tap "Start"']),
'tell papa':(Mail,'Messages',['tap "Papa Reached? 8:02"','type "reached safely"','tap "Send"'])})
FRESH=[('wake up','',dict(want='7:00')),('wake up','at 5:45 am',dict(want='5:45',add='New',save='Done')),('ride to office','',dict(want='manyata tech park',tip=1)),('ride to office','but to Cubbon Park by metro',dict(want='cubbon park',mode='Transit',go='Start navigation')),('ride to office','to Indiranagar',dict(want='indiranagar',search='Where to?',dir='Route')),
('tell papa','',dict(to='Papa',want='reached safely')),('tell papa','that I will be late',dict(to='Papa',want='be late',box='Write a message')),('tell papa','but tell Riya happy birthday',dict(to='Riya',want='happy birthday',send='Send SMS'))]
if __name__=='__main__':
    import litert_lm
    from huggingface_hub import hf_hub_download
LEARN="""A person showed a job on their phone. Explain it, so that someone else can do it on a phone where the screens look different.
First write GOAL: and the result they want, in one short sentence.
Then write one line for every numbered step, with the same number, saying in 2 to 8 plain words what the step is for. Keep the names and words that the person chose, such as a dish, a place, a chat or a time. Leave out prices, times of messages, counters and other things that just happened to be there. A step that types starts with the word type and then has only the typed words.
Example:
Name: book ride
App: Uber
1 tap "Where to?"
2 type "airport"
3 tap "Kempegowda Airport Terminal 1 36 km"
4 tap "Uber Go 45 min ₹780"
5 tap "Confirm pickup"
GOAL: an Uber Go ride to the airport
1 open the search for a place
2 type airport
3 choose the airport from the results
4 choose Uber Go
5 confirm the pickup"""
ADAPT="""You know a job, step by step. Now the person asks for it again with a wish. Copy all lines and change only the words that the wish changes. Replace the old words, do not add them. Keep the same number of steps and the same numbers.
Example:
GOAL: an Uber Go ride to the airport
1 open the search for a place
2 type airport
3 choose the airport from the results
4 choose Uber Go
5 confirm the pickup
Wish: to MG Road by auto
GOAL: an auto ride to MG Road
1 open the search for a place
2 type MG Road
3 choose MG Road from the results
4 choose the auto
5 confirm the pickup

Example:
GOAL: a birthday post that says happy birthday Neha
1 start a new post
2 type happy birthday Neha
3 publish the post
Wish: saying congratulations Arun
GOAL: a post that says congratulations Arun
1 start a new post
2 type congratulations Arun
3 publish the post"""
FIND="""You help someone use a phone. You get the one step to do now and the numbered things on the screen. Reply with only the number of the thing to press for this step.
Names can differ from the step: a basket is a cart, Done or a tick saves, Silence means mute, a route means directions.
If nothing on this screen does this step, reply only NONE. Then something else has to happen first.
Example:
Step: open the cart
1 "Back"
2 "Search"
3 "2 items Go to basket"
Answer: 3
Example:
Step: open the cart
1 "Rate your last order"
2 "Submit"
3 "Skip"
Answer: NONE
Example:
Step: choose the airport from the results
1 "Back"
2 box "Where to?" (airport)
3 "Airport Road bus stop"
4 "Kempegowda International Airport"
Answer: 4
Example:
Step: choose the auto
1 "Pick a pickup point"
2 "Gate 1"
3 "Confirm"
Answer: NONE"""
HELP="""You help someone use a phone. The step they want can't be done on this screen yet. Choose what gets them closer.
An advert, offer, tip or request that has nothing to do with the step: close it with Not now, Skip, Dismiss, Got it or Close. Never allow, buy, pay or join.
A question that belongs to the job: take the usual choice and the button that goes on, such as Continue, Next, Add or OK.
Reply with only a number, or SCROLL if it is an ordinary list that may continue below, or BACK if this is the wrong place.
Example:
Step: choose the auto
1 "Get 50% off with Uber One"
2 "Join now"
3 "No thanks"
Answer: 3
Example:
Step: choose the auto
1 "Pick a pickup point"
2 "Gate 1"
3 "Confirm"
Answer: 3
Example:
Step: open battery settings
1 "Search settings"
2 "Wi-Fi"
3 "Apps"
Answer: SCROLL"""
CHECK="""Someone wants to do one step on a phone and is about to press a button. Would pressing it do this step? A different name for the same thing is fine. Another person, dish, place or time is not fine. Reply only YES or NO.
Step: open the cart
Button: 2 items Go to basket
YES
Step: choose the airport from the results
Button: Airport Hotel ₹2,400
NO
Step: mute the notifications
Button: Unmute notifications
NO"""
line=lambda i,x: f'{i+1} box "{x[0]}" ({x[2] or "empty"})' if x[1]==B else f'{i+1} switch "{x[0]}" ({x[2]})' if x[1]==S else f'{i+1} "{x[0]}"'
W=lambda s:re.sub(r'[^\w: ]+',' ',s.lower()).split()
def lines(a,n,old):
    g=(re.search(r'GOAL:\s*(.+)',a) or [0,''])[1].strip(); d={int(m[1]):m[2].strip().strip('"') for m in re.finditer(r'(?m)^\s*(\d+)[.):]?\s+(.+)$',a)}
    return g,[d.get(i+1,old[i]) for i in range(n)]
class Run:
    def __init__(s,ask,app,goal,steps,acts,on): s.ask,s.app,s.goal,s.steps,s.acts,s.on=ask,app,goal,steps,acts,on; s.log=[]
    def num(s,sys,step,items,skip=()):
        L=[(i,x) for i,x in enumerate(items) if x[0] not in skip]; a=s.ask(sys,f'Step: {step}\n'+'\n'.join(line(j,x) for j,(i,x) in enumerate(L))+'\nAnswer:',12); m=re.search(r'\d+',a)
        return (L[int(m[0])-1][0] if m and 0<int(m[0])<=len(L) else None),a.upper()
    def find(s,step,items,skip=()):
        i,a=s.num(FIND,step,items,skip)
        if i is None: return None
        if VAR=='D' and items[i][1]!=S and not s.ask(CHECK,f'Step: {step}\nButton: {items[i][0]}',4).upper().startswith('YES'): s.log.append(f'(checker refused {items[i][0][:24]})'); return None
        return i
    def go(s):
        k=0; tries=0; skip=set(); helped=0
        while k<len(s.steps):
            if len(s.log)>40: return 'too long'
            it=s.app.items(); st=s.steps[k]; key=(s.app.p,str(it))
            if s.acts[k]=='type':
                if any(x[1]==B for x in it): s.app.type(re.sub(r'^type\s+','',st,flags=re.I).strip('"')); s.log.append(st); k+=1; skip=set(); helped=0; continue
                i=None
            else: i=s.find(st,it,skip)
            if i is not None:
                l,kind,on=it[i]
                if kind==S and s.on[k] and on==s.on[k]: s.log.append(f'already {on}: {l}'); k+=1; continue
                if re.match(r'un[a-z]+',l.lower()) and l.lower()[2:].split()[0] in ' '.join(W(st)): return 'already done'
                if re.search(r'\b(pay|buy|place order|checkout)\b',l.lower()): return 'stopped before paying'
                s.app.tap(l); s.log.append(f'{k+1}:{l[:26]}')
                if (s.app.p,str(s.app.items()))==key and kind!=B and not s.app.ok and k+1<len(s.steps):
                    # pressing changed nothing: a choice was marked, or it was the wrong thing. The next step tells.
                    pass
                k+=1; skip=set(); helped=0; continue
            # maybe the next step can be done here already
            if k+1<len(s.steps):
                nx=s.steps[k+1]
                if s.acts[k+1]=='type' and any(x[1]==B for x in it): s.log.append(f'(skip {k+1})'); k+=1; continue
                if s.acts[k+1]!='type' and helped==0:
                    j=s.find(nx,it)
                    if j is not None and VAR=='D': s.log.append(f'(skip {k+1})'); k+=1; continue
            if helped>=5: return f'stuck at {st}'
            i,a=s.num(HELP,st,it,skip); helped+=1
            if i is not None:
                l=it[i][0]
                if re.search(r'\b(pay|buy|allow|join|premium|checkout)\b',l.lower()): skip.add(l); continue
                s.app.tap(l); s.log.append(f'help:{l[:26]}')
                if (s.app.p,str(s.app.items()))==key: skip.add(l)
            elif 'BACK' in a: s.app.back(); s.log.append('back')
            else: s.app.scroll(1); s.log.append('scroll')
        return 'done'
if __name__=='__main__':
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
            raw=[re.sub(r'^tap ','',x).strip('"') if x.startswith('tap') else x.replace('"','') for x in d]
            a=ask(LEARN,f'Name: {n}\nApp: {app}\n'+'\n'.join(f'{i+1} {s}' for i,s in enumerate(d))); KN[n]=lines(a,len(d),raw); print('LEARNED',n,KN[n],flush=True)
        for title,rows in (('KNOWN APPS',RUN),('NEW APPS',FRESH)):
            won=old=0
            for n,w,o in rows:
                c,_,d=DEMO[n]; goal,st=KN[n]; acts=[x.split(' ')[0] for x in d]; on=['on' if 'Dark theme"' in x and 'Display' not in x else None for x in d]
                st=[('type '+re.sub(r'^type\s+','',x,flags=re.I)) if k=='type' else x for x,k in zip(st,acts)]
                if w:
                    a=ask(ADAPT,f'GOAL: {goal}\n'+'\n'.join(f'{i+1} {x}' for i,x in enumerate(st))+f'\nWish: {w}'); goal,st=lines(a,len(d),st)
                app=c(**o); r=Run(ask,app,goal,st,acts,on); res=r.go(); ok=(app.done() if hasattr(app,'done') else app.ok) and not app.bad and (res in('done','already done')); won+=ok; x=replay(DEMO[n],o); old+=x
                print('OK  ' if ok else 'MISS',n,'|',w,'|',{k:v for k,v in o.items() if k not in('want','to')},'fixed',x,'=>',res,app.bad,'\n     ',goal,'|',st,'\n     ',' > '.join(r.log),flush=True)
            print('SCORE',VAR,title,'graph',won,'fixed replay',old,'of',len(rows),'| s per thought',round(sum(tm)/len(tm),1),'thoughts',len(tm),flush=True)
