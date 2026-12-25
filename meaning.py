import re,json,sys,time
K=open('graph_kt.txt').read()
def skill(name):
    b=K[K.index(f'val {name} = Skill('):]; b=b[:b.index('\n\n')]
    strs=[json.loads('"'+m+'"') for m in re.findall(r'"((?:[^"\\]|\\.)*)"',b.replace('"""','"'))]
    return strs[1],list(zip(strs[2::2],strs[3::2]))
JOB,JX=skill('JOB'); ADAPT,AX=skill('ADAPT')
if __name__=='__main__' and len(sys.argv)>1 and sys.argv[1]=='show': print(JOB[:80],len(JX),JX[-1]); print(ADAPT[:80],len(AX),AX[0]); sys.exit()
JOBS=[('dinner order','Kadai Paneer from Punjabi Dhaba is in the Swiggy cart','Swiggy',[('dish','kadai paneer')]),('quiet the group','notifications for the Cricket Group are muted','WhatsApp',[('group','Cricket Group'),('time','Always')]),('morning music','the Morning Ragas playlist is playing','Spotify',[('music','morning ragas')]),
('wake up','an alarm for 7:00 am has been saved','Clock',[('time','7:00 am')]),('ride to office','directions to Manyata Tech Park by two-wheeler have started','Maps',[('place','manyata tech park'),('mode','Two-wheeler')]),('tell papa','the message reached safely has been sent to Papa','Messages',[('person','Papa'),('message','reached safely')]),('movie night','2 seats for Kantara 3 at PVR Forum Mall are selected','BookMyShow',[('movie','Kantara 3'),('cinema','PVR Forum Mall'),('number','2')])]
S=[('order butter chicken',1,'butter chicken'),('I want masala dosa for dinner',1,'masala dosa'),('get me some biryani',1,'biryani'),('mute the family group',2,'family'),('stop the notifications from Office Group for a week',2,'office group'),('play some lofi beats',3,'lofi beats'),('put on Arijit Singh',3,'arijit singh'),('set an alarm for 6 am',4,'6 am'),('wake me at 5:30 tomorrow',4,'5:30'),('take me to Indiranagar',5,'indiranagar'),('navigate to the airport by car',5,'airport'),('let Papa know I am leaving now',6,'leaving now'),('text Riya that I am late',6,'riya'),('book 3 tickets for Dune at INOX',7,'dune'),('get two seats for Love Letter',7,'love letter'),
('what is the weather in Pune',0,''),('turn on dark mode in settings',0,''),('how much is a movie ticket',0,''),('open the camera',0,''),('delete the cricket group',0,''),('call Papa',0,''),('is paneer healthy',0,''),('compare prices of headphones',0,''),('add milk to my shopping list',0,''),('uninstall Swiggy',0,''),('post a photo on Instagram',0,''),('turn on airplane mode',0,'')]
import litert_lm
from huggingface_hub import hf_hub_download
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
    def ask(s,X,q):
        with e.create_conversation(messages=[T('system',s)]+[T(r,t) for a,c in X for r,t in (('user',a),('model',c))]) as c: return ''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
    right=ad=n=0; wrong_yes=0
    for s,want,has in S:
        a=ask(JOB,JX,'\n'.join(f'{i+1} {j[0]}: {j[1]}' for i,j in enumerate(JOBS))+f'\nSentence: {s}'); m=re.search(r'\d+',a); got=int(m[0]) if m else 0; ok=got==want; right+=ok; wrong_yes+=(got!=want and got>0)
        line=''
        if want:
            j=JOBS[want-1]; b=ask(ADAPT,AX,f'Job: {j[0]}, {j[2]}\n'+'\n'.join(f'{i+1} {k}: {v}' for i,(k,v) in enumerate(j[3]))+f'\nWish: {s}'); n+=1; ad+=has in b.lower(); line=b.replace('\n',' / ')
        print('OK  ' if ok else 'MISS',s,'| want',want,'got',got,'|',line,flush=True)
    print('SCORE meaning',right,'of',len(S),'wrong job offered',wrong_yes,'| wish taken',ad,'of',n)
