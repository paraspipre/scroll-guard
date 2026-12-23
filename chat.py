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
tryrun('Qwen 0.6B few-shot',q,qm,1280)
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
SYS=json.load(open('config.json'))['talk']['system'].replace(' You cannot delete, send or change anything.','')
DO="\nYou can also use this phone. If their latest message asks you to do something on it, in any words or language, reply with only one line that starts with DO: and one of these commands, and nothing else:\n"+'\n'.join('DO: '+k for k in KINDS.split('\n'))+"\nExamples:\n"+'\n'.join(f'"{a}" -> DO: {b}' for a,b in SHOTS if b!='chat')+"\nNever say that you can't open apps, send messages or call, and never claim you did it. For questions and ordinary talk, just answer normally."
tryrun('Gemma talk+DO',g,lambda:[T('system',SYS+DO)],4096)
tryrun('Gemma classifier few-shot',g,lambda:[T('system','Turn what the person says into one phone command, or chat if they only talk. Reply with only the command.\nCommands:\n'+KINDS+'\nchat\nExamples:\n'+'\n'.join(f'{a} -> {b}' for a,b in SHOTS))],4096)
