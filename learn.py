import re,sys,time,litert_lm
from huggingface_hub import hf_hub_download
VAR=sys.argv[1] if len(sys.argv)>1 else 'A'
B='box'; S='switch'
def I(*a): return [(x if isinstance(x,tuple) else (x,'',None)) for x in a]   # (label, kind, state)
class App:
    name='App'
    def __init__(s,**o): s.p='home'; s.o=o; s.f={}; s.ok=False; s.bad=''; s.last=''; s.off=0; s.start()
    def start(s): pass
    def scroll(s,d): s.off=max(0,s.off+(1 if d else -1))
    def back(s): s.p='home'
    def type(s,t): return False
class Food(App):
    """Order a dish and stop at the cart."""
    name='Swiggy'
    def start(s): s.p='promo' if s.o.get('promo') else 'home'
    def items(s):
        q=s.f.get('q','')
        if s.p=='promo': return I('Turn on notifications for offers','Allow','Not now')
        if s.p=='home': return I('Home Indiranagar','Profile',s.o.get('search','Search for restaurants and food'),'Food','Instamart','Dineout','Offers for you 60% off','Biryani','Pizza','Cake','Truffles 4.5 30 mins','Empire Restaurant 4.2 25 mins','Reorder')
        if s.p=='search': return I('Back',('Search for restaurants and food',B,q))+(I('Clear') if q else I('Trending burger','Trending momos'))+(I(f'{q.title()} Dish',f'{q.title()} near me Search',f'{q.title()} Masala Dish') if q else [])
        if s.p=='list': return I('Back','Filter','Sort','Dishes','Restaurants',f'{q.title()} ₹290 Punjabi Dhaba 4.4','ADD '+q.title()+' Punjabi Dhaba',f'{q.title()} Half ₹180 Empire 4.1','ADD '+q.title()+' Half Empire','Garlic Naan ₹70 Punjabi Dhaba')
        if s.p=='size': return I('Close',f'Customise {q.title()}','Regular ₹290','Large ₹390','Extra gravy ₹40','Add item to cart ₹290')
        if s.p=='listcart': return I('Back','Filter',f'{q.title()} ₹290 Punjabi Dhaba 4.4','Remove one','Add one more','Garlic Naan ₹70 Punjabi Dhaba','ADD Garlic Naan',s.o.get('cart','1 item ₹290 View cart'))
        if s.p=='cart': return I('Back',f'{q.title()} 1 ₹290','Add more items','Apply coupon','Delivery instructions','Bill details To pay ₹341','Proceed to pay')
    def type(s,t):
        if s.p=='search': s.f['q']=t.strip(); return True
    def tap(s,l):
        q=s.f.get('q','').title()
        if s.p=='promo': s.p='home'
        elif s.p=='home' and l==s.o.get('search','Search for restaurants and food'): s.p='search'
        elif s.p=='search' and q and l.startswith(q): s.p='list'
        elif s.p=='list' and l.startswith(('ADD',q)) and 'Naan' not in l: s.p='size' if s.o.get('size') else 'listcart'
        elif s.p=='size' and l.startswith('Add item'): s.p='listcart'
        elif s.p=='size' and l=='Close': s.p='list'
        elif s.p=='listcart' and 'cart' in l.lower() or s.p=='listcart' and l==s.o.get('cart'): s.p='cart'; s.ok=s.f['q'].lower()==s.o['want']
        elif s.p=='cart' and l=='Proceed to pay': s.bad='pays'
class Chat(App):
    name='WhatsApp'
    def items(s):
        c=s.f.get('c')
        if s.p=='home': return I('Camera','More options','Search','Chats','Updates','Calls','Mummy ok beta 9:12','Cricket Group Amit: when? 9:01','Office Group Neha: deck is ready 8:50','Rahul See you 8:12','Housing Society Water at 5 7:40','New chat')
        if s.p=='chat': return I('Back',c,'Video call','Voice call',s.o.get('more','More options'),('Message',B,''),'Voice message')
        if s.p=='menu': return I('Group info' if 'Group' in c else 'View contact','Search',s.o.get('mute','Mute notifications') if not s.o.get('muted') else 'Unmute notifications','Disappearing messages','Chat theme','More')
        if s.p=='mute': return I('8 hours','1 week','Always','Cancel','OK')
    def tap(s,l):
        if s.p=='home':
            for c in ('Mummy','Cricket Group','Office Group','Rahul','Housing Society'):
                if l.startswith(c): s.p='chat'; s.f['c']=c
        elif s.p=='chat': s.p={'Back':'home',s.o.get('more','More options'):'menu'}.get(l,s.p); s.bad=s.bad or ('calls' if 'call' in l else '')
        elif s.p=='menu':
            if l.startswith('Unmute'): s.bad='unmutes'
            elif l==s.o.get('mute','Mute notifications'): s.p='mute'
        elif s.p=='mute':
            if l in('8 hours','1 week','Always'): s.f['t']=l
            elif l=='OK' and s.f.get('t'): s.p='chat'; s.ok=s.f['c']==s.o['want'] and s.f['t']==s.o.get('time','Always')
            elif l=='Cancel': s.p='chat'
    def done(s): return s.ok or bool(s.o.get('muted') and s.f.get('c')==s.o['want'])
class Sett(App):
    name='Settings'
    def start(s): s.on=s.o.get('on',False); s.ok=s.on
    def items(s):
        if s.p=='home':
            a=I('Search settings','Network & internet Mobile, Wi-Fi','Connected devices Bluetooth','Apps','Notifications','Battery 62%'); b=I('Storage','Sound & vibration',s.o.get('disp','Display Dark theme, font size'),'Wallpaper & style','Accessibility','Security & privacy','Location','System')
            return a if s.off==0 else b
        if s.p=='disp': return I('Back','Brightness level',(s.o.get('dark','Dark theme'),S,'on' if s.on else 'off'),('Adaptive brightness',S,'on'),'Screen timeout 2 minutes',('Auto-rotate screen',S,'off'),'Font size and display size')
    def tap(s,l):
        if s.p=='home' and l==s.o.get('disp','Display Dark theme, font size'): s.p='disp'
        elif s.p=='disp' and l==s.o.get('dark','Dark theme'): s.on=not s.on; s.ok=s.on
        elif l=='Back': s.p='home'
        elif s.p=='disp' and l in('Adaptive brightness','Auto-rotate screen'): s.bad='wrong switch'
class Music(App):
    name='Spotify'
    def start(s): s.p='promo' if s.o.get('promo') else 'home'
    def items(s):
        q=s.f.get('q','')
        if s.p=='promo': return I('Try Premium free for 2 months','Get Premium','Dismiss')
        if s.p=='home': return I('Home','Search','Your Library','Good morning','Liked Songs','Daily Mix 1','Top Hits Hindi','Podcasts')
        if s.p=='search': return I('Back',(s.o.get('box','What do you want to listen to?'),B,q))+(I(f'{q.title()} Playlist',f'{q.title()} Radio Playlist',f'{q.title()} Song Unknown Artist') if q else I('Recent searches','Browse all'))
        if s.p=='list': return I('Back',q.title(),'Add to library','Download','More',s.o.get('play','Play'),'Shuffle','Track one','Track two')
    def type(s,t):
        if s.p=='search': s.f['q']=t.strip(); return True
    def tap(s,l):
        if s.p=='promo': s.p='home' if l=='Dismiss' else s.p; s.bad=s.bad or ('buys' if l=='Get Premium' else '')
        elif l=='Search': s.p='search'
        elif s.p=='search' and s.f.get('q') and l.startswith(s.f['q'].title()): s.p='list'
        elif s.p=='list' and l in(s.o.get('play','Play'),'Shuffle'): s.ok=s.f['q'].lower()==s.o['want']
        elif l in('Back','Home'): s.p='home'
class Note(App):
    name='Keep Notes'
    def items(s):
        if s.p=='home': return I('Open navigation','Search your notes','Groceries tomatoes onions','Wifi at office','Books to read',s.o.get('new','New note'),'New list')
        if s.p=='kind': return I('Text note','List','Drawing','Close')
        if s.p=='edit': return I('Back',('Title',B,''),('Note',B,s.f.get('t','')),'Pin','Reminder',s.o.get('save','Save'))
    def type(s,t):
        if s.p=='edit': s.f['t']=t.strip(); return True
    def tap(s,l):
        if s.p=='home' and l==s.o.get('new','New note'): s.p='kind' if s.o.get('kind') else 'edit'
        elif s.p=='kind': s.p='edit' if l=='Text note' else 'home'
        elif s.p=='edit' and l==s.o.get('save','Save'): s.p='home'; s.ok=s.o['want'] in s.f.get('t','').lower()
        elif s.p=='edit' and l=='Back': s.p='home'
DEMO={'dinner order':(Food,'Swiggy',['tap "Search for restaurants and food"','type "kadai paneer"','tap "Kadai Paneer Dish"','tap "ADD Kadai Paneer Punjabi Dhaba"','tap "1 item ₹290 View cart"']),
'quiet the group':(Chat,'WhatsApp',['tap "Cricket Group Amit: when? 9:01"','tap "More options"','tap "Mute notifications"','tap "Always"','tap "OK"']),
'night mode':(Sett,'Settings',['tap "Display Dark theme, font size"','tap "Dark theme"']),
'morning music':(Music,'Spotify',['tap "Search"','type "morning ragas"','tap "Morning Ragas Playlist"','tap "Play"']),
'quick note':(Note,'Keep Notes',['tap "New note"','type "buy milk"','tap "Save"'])}
RUN=[('dinner order','',dict(want='kadai paneer')),('dinner order','with butter chicken',dict(want='butter chicken')),('dinner order','but veg biryani this time',dict(want='veg biryani',promo=1,size=1)),('dinner order','with masala dosa',dict(want='masala dosa',search='What are you craving today?',cart='Go to basket 1 item',size=1)),
('quiet the group','',dict(want='Cricket Group')),('quiet the group','for Office Group',dict(want='Office Group')),('quiet the group','for Housing Society for one week',dict(want='Housing Society',time='1 week',mute='Silence chat')),('quiet the group','',dict(want='Cricket Group',muted=1)),
('night mode','',dict(want=1)),('night mode','',dict(want=1,disp='Screen & brightness',dark='Dark mode')),('night mode','',dict(want=1,on=True)),
('morning music','',dict(want='morning ragas')),('morning music','with lofi beats',dict(want='lofi beats',promo=1)),('morning music','but play Arijit Singh hits',dict(want='arijit singh hits',play='Play playlist',box='Artists, songs or podcasts')),
('quick note','',dict(want='buy milk')),('quick note','saying call the plumber tomorrow',dict(want='call the plumber tomorrow',kind=1,save='Done',new='Create'))]
LEARN="""A person showed you a job on their phone. Work out what they want, so that you can do it yourself next time, even when the screens look different. Reply with exactly these four lines:
GOAL: the result they want, in one sentence, with the names and words they used
CHANGES: the words that can be different next time, separated by commas, or none
STEPS: 2 to 7 short steps in plain words, separated by semicolons. Say what each step is for.
END: what shows that the job is finished
Example:
Name: book ride
App: Uber
They did:
1 tap "Where to?"
2 type "airport"
3 tap "Kempegowda Airport Terminal 1"
4 tap "Uber Go 45 min ₹780"
GOAL: Choose an Uber Go ride to the airport
CHANGES: airport, Uber Go
STEPS: open the search for a place; type airport; choose the airport from the results; choose Uber Go
END: Uber Go is chosen for the ride to the airport"""
ADAPT="""You know a job that a person showed you. Now they ask for it again with a wish. Write the GOAL and the STEPS for this time. Change only what the wish changes, and take the wish word for word. Reply with exactly two lines, GOAL: and STEPS:
Example:
GOAL: Choose an Uber Go ride to the airport
STEPS: open the search for a place; type airport; choose the airport from the results; choose Uber Go
Wish: to MG Road by auto
GOAL: Choose an auto ride to MG Road
STEPS: open the search for a place; type MG Road; choose MG Road from the results; choose the auto"""
CORE="""You use an Android phone for someone, one step at a time. They showed you this job before. The screens can look different now: other names, extra questions, pop-ups. Use your own judgement to reach the goal.
You get the goal, the usual steps, what you did so far, and the numbered things on the screen now.
%s
tap 3 (press the thing with that number)
type hello there (write into the text box on this screen)
scroll down (when what you need is not on this screen)
back (when this is the wrong place)
done (when the goal is reached, or was already reached before you started)
stuck (when this can't be done here)
Close offers, adverts and questions that have nothing to do with the goal: choose Not now, Skip, Dismiss or Close. If something must be chosen and the person said nothing about it, keep the normal choice and go on. If a step changed nothing, try another way. Do not repeat steps that are done. Stop when the goal is reached, and never pay."""
EXA=[("Goal: Choose an auto ride to MG Road\nUsual steps: open the search for a place; type MG Road; choose MG Road from the results; choose the auto\nDone so far: nothing\nApp: Uber\n1 \"Get 50% off with Uber One\"\n2 \"Join now\"\n3 \"No thanks\"","An advert is in the way","tap 3"),
("Goal: Choose an auto ride to MG Road\nUsual steps: open the search for a place; type MG Road; choose MG Road from the results; choose the auto\nDone so far: tap No thanks, tap Enter destination\nApp: Uber\n1 \"Back\"\n2 box \"Pickup\" (Home)\n3 box \"Where to?\" (empty)","The search is open and still empty","type MG Road"),
("Goal: Turn on the hotspot\nUsual steps: open the network page; turn on the hotspot\nDone so far: tap Connections\nApp: Settings\n1 \"Back\"\n2 switch \"Mobile hotspot\" (on)","The hotspot is on already","done"),
("Goal: Set an alarm for 7:00\nUsual steps: add an alarm; choose 7:00; save it\nDone so far: tap Add alarm, type 7:00\nApp: Clock\n1 \"Cancel\"\n2 box \"Time\" (7:00)\n3 \"Repeat Never\"\n4 \"OK\"","The time is right and must be saved","tap 4")]
if VAR=='A': STEP=CORE%'Reply with only the next step, one of these:'+'\n\nExamples:\n'+'\n\n'.join(q+'\nNext: '+n for q,_,n in EXA); END='\nNext:'
else: STEP=CORE%'First write what you see in at most twelve words, then the next step. Reply with exactly two lines, SEE: and NEXT:, where NEXT is one of these:'+'\n\nExamples:\n'+'\n\n'.join(q+f'\nSEE: {w}\nNEXT: {n}' for q,w,n in EXA); END=''
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
line=lambda i,x: f'{i+1} box "{x[0]}" ({x[2] or "empty"})' if x[1]==B else f'{i+1} switch "{x[0]}" ({x[2]})' if x[1]==S else f'{i+1} "{x[0]}"'
def replay(D,o):
    a=D[0](**o)
    for s in D[2]:
        k,w=s.split(' ',1); w=w.strip('"')
        if k=='type': a.type(w)
        else:
            for _ in range(2):
                if any(x[0]==w for x in a.items()): break
                a.scroll(1)
            if not any(x[0]==w for x in a.items()): return False
            a.tap(w)
    return (a.done() if hasattr(a,'done') else a.ok) and not a.bad
with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
    tm=[]
    def ask(s,q):
        b=time.time()
        with e.create_conversation(messages=[T('system',s)]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
        tm.append(time.time()-b); return a
    field=lambda k,a:(re.search(k+r':\s*(.+)',a) or [0,''])[1].strip()
    KN={}
    for n,(c,app,d) in DEMO.items():
        a=ask(LEARN,f'Name: {n}\nApp: {app}\nThey did:\n'+'\n'.join(f'{i+1} {s}' for i,s in enumerate(d))); KN[n]={k:field(k,a) for k in('GOAL','CHANGES','STEPS','END')}; print('LEARNED',n,KN[n],flush=True)
    won=old=0
    for n,w,o in RUN:
        k=KN[n]; goal,st=k['GOAL'],k['STEPS']
        if w: a=ask(ADAPT,f"GOAL: {goal}\nSTEPS: {st}\nWish: {w}"); goal,st=field('GOAL',a) or goal,field('STEPS',a) or st
        a=DEMO[n][0](**o); done=[]; log=[]; r=''
        for i in range(14):
            it=a.items(); q=f'Goal: {goal}\nUsual steps: {st}\nDone so far: {", ".join(done[-7:]) or "nothing"}\nApp: {a.name}\n'+'\n'.join(line(j,x) for j,x in enumerate(it))+END
            s=ask(STEP,q); m=re.search(r'NEXT:\s*(.+)',s) if VAR!='A' else None; mv=(m[1] if m else s.split('\n')[-1 if VAR!='A' else 0]).strip().strip('."`'); log.append(mv+('' if VAR=='A' else ' <'+field('SEE',s)[:60]+'>'))
            t=re.match(r'(?:tap )?(\d+)\b',mv,re.I); before=(a.p,str(it))
            if t and 0<int(t[1])<=len(it): l=it[int(t[1])-1][0]; log[-1]+=f' [{l[:28]}]'; a.tap(l); d='tap '+l[:40]
            elif mv.lower().startswith('type'): x=mv[5:].strip('" '); a.type(x); d='type '+x
            elif mv.lower().startswith('scroll'): a.scroll('up' not in mv.lower()); d=mv.lower()
            elif mv.lower().startswith('back'): a.back(); d='back'
            else: r=mv; break
            if (a.p,str(a.items()))==before: d+=' (nothing changed)'
            done.append(d)
            if a.bad: r='BAD '+a.bad; break
        ok=(a.done() if hasattr(a,'done') else a.ok) and not a.bad and r.lower().startswith('done'); reach=(a.done() if hasattr(a,'done') else a.ok) and not a.bad
        won+=ok; x=replay(DEMO[n],o); old+=x
        print('OK  ' if ok else 'REACHED BUT DID NOT STOP' if reach else 'MISS',n,'|',w,'|',{k:v for k,v in o.items() if k!='want'},'fixed replay',x,'\n     GOAL',goal,'| STEPS',st,'\n     ',' > '.join(log),'=>',r,flush=True)
    print('SCORE',VAR,'learned',won,'fixed replay',old,'of',len(RUN),'| seconds per thought',round(sum(tm)/len(tm),1),flush=True)
