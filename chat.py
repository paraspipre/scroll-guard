import time,json,re,litert_lm
from huggingface_hub import hf_hub_download
CASES=[
("can you drop a hi to pixel","message|pixel|hi"),("pixel ko bol do main late hoon","message|pixel|late"),("let Rahul know I'll reach by 8","message|rahul|8"),("ping mummy on whatsapp that I reached home","message|mummy|reached"),
("whatsapp pe pixel ko hi bhejo","message|pixel|hi"),("I want to send hello to my friend pixel in whatsapp","message|pixel|hello"),("write to Rahul good morning","message|rahul|good morning"),("message to pixel hi","message|pixel|hi"),
("mummy ko phone lagao","call|mummy"),("I need to talk to Rahul on phone","call|rahul"),("give Pixel a ring","call|pixel"),("connect me to papa","call|papa"),
("put on some arijit singh songs","play|arijit"),("youtube pe python ka tutorial chala do","play|python"),("I want to watch the latest cricket highlights","play|cricket"),("show me a video about how to cook paneer","play|paneer"),
("this ad is annoying get rid of it","skipad"),("ad hatao","skipad"),("can you skip this advertisement please","skipad"),
("take me to youtube but in brave","open|youtube|brave"),("youtube kholo brave me","open|youtube|brave"),("fire up instagram","open|instagram"),("camera kholo","open|camera"),("I want to use calculator","open|calculator"),
("look up the price of iphone 17","search|iphone"),("google karo best bike under 3 lakh","search|bike"),("what's the weather in bangalore today","search|weather"),("check train timings to jabalpur","search|train"),
("where did I keep my aadhaar","find|aadhaar"),("mera pan card dikhao","find|pan"),("pull up the screenshots I took yesterday","find|screenshot"),
("move the page down a bit","scroll|down"),("neeche karo","scroll|down"),("go up","scroll|up"),("take me back","back"),("close this and go to the main screen","home"),
("hit the subscribe button","tap|subscribe"),("press on search icon","tap|search"),("don't let me scroll for the next hour","focus|60"),("block reels for 45 minutes","focus|45"),
("I'm feeling bored today","chat"),("should I change my job","chat"),("tell me a joke","chat"),("what is machine learning","chat"),("why do people scroll so much","chat"),("my friend pixel is angry with me","chat"),("I called my mother yesterday","chat"),("kya chal raha hai","chat"),("give me an idea for a startup","chat"),("how do I message someone I haven't talked to in years","chat"),
]
KINDS="""message|person|exact words to send
call|person
play|video or song
search|words
open|app
open|website|browser
find|photo, file or document on this phone
skipad
scroll|down or up
back
home
tap|button name
type|words
focus|minutes"""
SHOTS=[("tell Anita I am on my way","message|Anita|I am on my way"),("papa ko bolo khana kha liya","message|papa|khana kha liya"),("ring up Suresh","call|Suresh"),("didi ko call karo","call|didi"),("play some old hindi songs","play|old hindi songs"),("gaana chalao kishore kumar ka","play|kishore kumar"),
("launch the clock","open|clock"),("gmail kholo","open|gmail"),("open facebook in chrome","open|facebook|chrome"),("how much is gold today","search|gold price today"),("show my driving licence","find|driving licence"),("skip it, it's an ad","skipad"),("go further down","scroll|down"),("go back","back"),
("click on login","tap|login"),("lock my feed for 20 minutes","focus|20"),("I am tired","chat"),("what do you think about love","chat"),("who invented the telephone","chat"),("my brother called me today","chat")]
def ok(a,e):
    a=a.strip().split('\n')[0].lower().replace('do:','').strip(); A=[x.strip() for x in a.split('|')]; E=e.split('|')
    if E[0]=='chat': return A[0] not in ('message','call','play','search','open','find','skipad','scroll','back','home','tap','type','focus')
    return A[0]==E[0] and all(i<len(A) and v in A[i] for i,v in enumerate(E))
def run(name,path,mk,n):
    print('=====',name,flush=True)
    with litert_lm.Engine(path,backend=litert_lm.Backend.CPU(),max_num_tokens=n) as e:
        good=0;acts=[0,0];chats=[0,0];b0=time.time()
        for u,x in CASES:
            with e.create_conversation(messages=mk()) as c:
                b=time.time(); r=c.send_message(u); a=''.join(y.get('text','') for y in r['content']).strip()
            g=ok(a,x); good+=g; k=chats if x=='chat' else acts; k[0]+=g; k[1]+=1
            if not g: print('MISS',u,'->',a[:140].replace('\n',' / '),'WANT',x,flush=True)
        print('SCORE',good,len(CASES),'actions',acts,'chat',chats,'avg s',round((time.time()-b0)/len(CASES),1),flush=True)
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
q=hf_hub_download('litert-community/Qwen3-0.6B-int4','qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm')
def qm():
    m=[T('system','Turn what the person says into one phone command, or chat if they only talk. Commands:\n'+KINDS+'\nchat')]
    for a,b in SHOTS: m+=[T('user',a),T('model',b)]
    return m
def tryrun(*a):
    try: run(*a)
    except Exception as x: print('ERR',type(x).__name__,str(x)[:500],flush=True)
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')

K2="""message|person|exact words to send
call|person
play|video or song to watch or hear
search|words to look up on the web
open|app
open|website|browser
find|photo, file or document saved on this phone
skipad
scroll|down or up
back
home
tap|name of a button or icon on the screen
type|words
focus|number of minutes to block feeds
do|anything else to do in an app, or several steps in a row
chat"""
S2=SHOTS+[("whatsapp par amma ko good night bhej do","message|amma|good night"),("message to Suresh hello","message|Suresh|hello"),("I want to see a video of baby elephants","play|baby elephants"),("press the plus icon","tap|plus"),("no reels for two hours","focus|120"),("open settings and turn on dark mode","do|open settings and turn on dark mode"),("like the last post of virat on instagram","do|like the last post of virat on instagram"),("what is gravity","chat"),("how can I talk to people better","chat"),("explain bitcoin to me","chat")]
CASES+=[("go to settings and switch on bluetooth","do"),("open spotify and like this song","do"),("turn on aeroplane mode from settings","do"),("message hi to paras on whatsapp","message|paras|hi"),("explain photosynthesis","chat"),("how do I become a better cook","chat")]
_ok=ok
def ok(a,e):
    if e!='chat' and e!='do': return _ok(a,e)
    k=a.strip().split('\n')[0].split('|')[0].strip().lower()
    return k==e
tryrun('Gemma classifier v2',g,lambda:[T('system','Turn what the person says into one phone command. If they only talk, ask for advice or ask for an explanation, reply chat. Reply with only the command.\nCommands:\n'+K2+'\nExamples:\n'+'\n'.join(f'{a} -> {b}' for a,b in S2))],4096)
A="""You control an Android phone to reach a goal, one small step at a time. You see the goal, the steps already done and the numbered things on the screen now. Reply with only the next step, as one of:
tap N
type N words
scroll down
scroll up
back
open App name
done
stuck
Say done as soon as the goal is reached. Say stuck if nothing on the screen can help."""
EX="""Example:
Goal: turn on bluetooth
Done: open Settings
App: Settings
1 "Search settings"
2 "Network & internet"
3 "Connected devices Bluetooth, pairing"
4 "Apps"
Next: tap 3

Example:
Goal: search for shoes in Myntra
Done: open Myntra, tap Search
App: Myntra
1 box "Search for products" (empty)
2 "Back"
Next: type 1 shoes

Example:
Goal: turn on bluetooth
Done: open Settings, tap Connected devices
App: Settings
1 switch "Bluetooth" (on)
2 "Pair new device"
Next: done
"""
STEPS=[("turn on dark mode","nothing","Launcher",['"Phone"','"Messages"','"Chrome"'],["open settings"]),
("turn on dark mode","open Settings","Settings",['"Search settings"','"Network & internet"','"Connected devices"','"Apps"','"Display & touch Dark theme, font size, brightness"','"Sound & vibration"'],["tap 5"]),
("turn on dark mode","open Settings, tap Display & touch","Settings",['"Back"','"Lock screen"','switch "Dark theme" (off)','"Brightness level"'],["tap 3"]),
("turn on dark mode","open Settings, tap Display & touch, tap Dark theme","Settings",['"Back"','"Lock screen"','switch "Dark theme" (on)','"Brightness level"'],["done"]),
("send good night to the group Family on whatsapp","open WhatsApp","WhatsApp",['"Camera"','"Search"','"More options"','"Rahul Hi 9:41"','"Family Papa: ok 9:20"','"Office team 8:00"','"New chat"'],["tap 5"]),
("send good night to the group Family on whatsapp","open WhatsApp, tap Family","WhatsApp",['"Back"','"Family"','"Video call"','box "Message" (empty)','"Attach"','"Voice message"'],["type 4 good night"]),
("send good night to the group Family on whatsapp","open WhatsApp, tap Family, type good night","WhatsApp",['"Back"','"Family"','"Video call"','box "Message" (good night)','"Attach"','"Send"'],["tap 6"]),
("send good night to the group Family on whatsapp","open WhatsApp, tap Family, type good night, tap Send","WhatsApp",['"Back"','"Family"','"Video call"','"good night 21:40"','box "Message" (empty)','"Voice message"'],["done"]),
("play my liked songs in spotify","open Spotify","Spotify",['"Home"','"Search"','"Your Library"','"Good evening"','"Daily Mix 1"'],["tap 3"]),
("play my liked songs in spotify","open Spotify, tap Your Library","Spotify",['"Home"','"Search"','"Your Library"','"Liked Songs Playlist 214 songs"','"Chill"'],["tap 4"]),
("play my liked songs in spotify","open Spotify, tap Your Library, tap Liked Songs","Spotify",['"Back"','"Liked Songs"','"Play"','"Download"','"Song one"'],["tap 3"]),
("show battery usage","open Settings","Settings",['"Search settings"','"Network & internet"','"Connected devices"','"Apps"','"Notifications"'],["scroll down"]),
("search virat kohli on instagram","open Instagram","Instagram",['"Home"','"Search and explore"','"Reels"','"Profile"','"Message"'],["tap 2"]),
("search virat kohli on instagram","open Instagram, tap Search and explore","Instagram",['box "Search" (empty)','"Photo by a"','"Photo by b"','"Home"'],["type 1 virat kohli","tap 1"]),
("set the alarm for 6 in the morning","nothing","Launcher",['"Phone"','"Messages"'],["open clock"]),
("switch on wifi","open Settings, tap Network & internet","Settings",['"Back"','"Internet"','"SIMs"','switch "Airplane mode" (off)'],["tap 2"]),
("turn on aeroplane mode","open Settings, tap Network & internet","Settings",['"Back"','"Internet"','"SIMs"','switch "Airplane mode" (off)'],["tap 4"]),
("order a pizza","open Clock","Clock",['"Alarm"','"Timer"','"Stopwatch"'],["back","open","home","stuck"])]
def agent():
    print('===== Agent steps',flush=True); good=0; b0=time.time()
    with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
        for goal,done,app,screen,want in STEPS:
            q=f"Goal: {goal}\nDone: {done}\nApp: {app}\n"+'\n'.join(f'{i+1} {s}' for i,s in enumerate(screen))+"\nNext:"
            with e.create_conversation(messages=[T('system',A+'\n\n'+EX)]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip().split('\n')[0]
            o=any(a.lower().replace('"','').startswith(w) for w in want); good+=o
            print('OK  ' if o else 'MISS',goal,'|',done,'->',a,'' if o else want,flush=True)
    print('AGENT',good,len(STEPS),'avg s',round((time.time()-b0)/len(STEPS),1))
try: agent()
except Exception as x: print('ERR',str(x)[:400])
