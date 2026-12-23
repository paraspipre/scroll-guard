import subprocess,sys,time,importlib.metadata as md,hashlib,resource
from huggingface_hub import hf_hub_download
for p in ('litert-lm-api','litert-lm'):
    try: print('PKG',p,md.version(p))
    except Exception as e: print('PKG',p,'none')
import litert_lm
print([x for x in dir(litert_lm) if x[0]!='_'])
SYS="You are Pixie, a friendly voice assistant on Paras's phone. Talk like a friend: one to three short spoken sentences, no lists, no emojis. Give a real opinion or idea first. Ask a question back only when it helps. Answer in the language they use. If you are not sure of a fact, say so and suggest a web search. You do not know today's news, scores, prices or weather. You cannot delete, send or change anything."
TALKS=[["Hi, how are you?","I'm bored and I keep opening Instagram","What can I do instead for 10 minutes?","I like the second one, why is it good?"],
["Should I buy a bike or keep using cabs in Bangalore?","My office is 12 km away","What are the downsides of the bike?","So what would you pick?"],
["Explain what machine learning is like I'm ten","Give me an example from a supermarket","What did I ask you first?"],
["My name is Paras and I had a bad day at work","My manager rejected my idea","How should I talk to him tomorrow?","What is my name?"],
["Who won the cricket match yesterday?","What is the capital of Australia?","How many legs do three dogs have?"],
["Yaar mujhe gym jaane ka mann nahi hai","Kal se shuru karun?"]]

for repo,f in [('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm'),('litert-community/Qwen3-1.7B','Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm')]:
    p=hf_hub_download(repo,f); h=hashlib.sha256()
    with open(p,'rb') as fh:
        for b in iter(lambda: fh.read(1<<24),b''): h.update(b)
    print('=====',f,h.hexdigest(),flush=True)
    try:
        b=time.time()
        with litert_lm.Engine(p,backend=litert_lm.Backend.CPU(),max_num_tokens=2048) as e:
            print('load',round(time.time()-b,1))
            for t in TALKS:
                with e.create_conversation(messages=[{'role':'system','content':[{'type':'text','text':SYS}]}]) as c:
                    for u in t:
                        b=time.time(); r=c.send_message(u); a=''.join(x.get('text','') for x in r['content'])
                        print('U:',u,'\nP:',a.replace('\n',' ')[:500],f'[{time.time()-b:.1f}s]',flush=True)
                print('--')
            print('peak MB',resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024)
    except Exception as x: print('ERR',type(x).__name__,str(x)[:400]); print(litert_lm.Engine.__init__.__doc__)
