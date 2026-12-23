import json,re,litert_lm
from huggingface_hub import hf_hub_download
src=open('chat.py').read()
env={}; 
for name in re.findall(r'^([A-Z_0-9]+)=\[',src,re.M):
    i=src.index('\n'+name+'=[')+1 if not src.startswith(name+'=[') else 0
    depth=0
    for j in range(i+len(name)+1,len(src)):
        if src[j]=='[': depth+=1
        if src[j]==']':
            depth-=1
            if depth==0: break
    try: env[name]=eval(src[i+len(name)+1:j+1],{})
    except Exception as e: print('skip',name,e)
sets={k:v for k,v in env.items() if v and isinstance(v[0],tuple) and len(v[0])==2 and k!='SHOTS'}
NEW=[("reply to him that I'm busy till 5","reply|busy"),("isko reply karo haan theek hai","reply|theek"),("answer her that I will come","reply|come"),("write back saying congratulations","reply|congrat"),("respond politely that I can't make it","reply"),
("fill in my details here","fill"),("ye form bhar do","fill"),("complete this application form for me","fill"),
("is this a good job for me","judge"),("ye job mere liye sahi hai kya","judge"),("does this role suit me","judge"),
("find me data analyst jobs in Pune and apply","apply|data analyst|pune"),("apply to machine learning jobs on naukri","apply|machine learning|naukri"),("bangalore me data scientist ki job ke liye apply karo","apply|data scientist|bangalore"),
("compare the price of iPhone 16 on Amazon and Flipkart","team"),("do a deep research on electric scooters and send it to Rahul","team"),("read all my notifications and tell me what is important","team"),("Sony headphones ka price compare karo","team"),("find the cheapest air fryer and message it to mummy","team"),("research best places to visit in December then remind me at 6 pm","team"),
("should I apply for a loan","chat"),("my reply made her angry","chat"),("I filled a form yesterday","chat"),("what should I research for my thesis","chat"),("tell me about job interviews","chat"),("I missed my bus","chat")]
o=json.load(open('config.json')); base=open('request.txt').read()
cmds="""reply|what to say  (answers the chat that is open now, when no name is given)
fill  (fills in the form on the screen)
judge  (says if the job on the screen suits the person)
apply|job title|city|job site  (finds jobs and applies)
team  (research, comparing prices, reading all notifications, or several different jobs in one sentence)
chat
Examples:
"""
shots="""reply that I will be late -> reply|I will be late
isko bol do kal milte hain -> reply|kal milte hain
fill this out for me -> fill
does this job fit me -> judge
apply for nurse jobs in Delhi on Indeed -> apply|nurse|Delhi|indeed
compare prices of running shoes -> team
research solar panels and send the answer to Meena -> team
which notifications matter -> team
I got a new job -> chat
"""
P=base.replace("chat\nExamples:\n",cmds+shots,1); assert P!=base
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
    def ask(s,q):
        with e.create_conversation(messages=[T('system',s)]) as c: return ''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
    for name,rows in list(sets.items())+[('NEW',NEW)]:
        ok=0
        for q,w in rows:
            a=ask(P,q).splitlines()[0]; p=w.lower().split('|'); good=a.lower().split('|')[0].strip()==p[0] and all(x in a.lower() for x in p[1:]); ok+=good
            if not good: print('MISS',name,q,'->',a,'WANT',w,flush=True)
        print(name,ok,len(rows),flush=True)
