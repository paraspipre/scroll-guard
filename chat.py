import json,urllib.request,time
from huggingface_hub import hf_hub_download,HfApi
from llama_cpp import Llama
api=HfApi()
for r in ['litert-community/Qwen3-0.6B','litert-community/Qwen3-1.7B','litert-community/Qwen3-4B','litert-community/Gemma3-1B-IT','litert-community/Qwen2.5-1.5B-Instruct','litert-community/gemma-4-E2B-it-litert-lm','litert-community/Qwen3.5-0.8B-LiteRT','litert-community/Qwen3.5-2B-LiteRT']:
    try:
        i=api.model_info(r,files_metadata=True); print('REPO',r,'gated',i.gated,i.card_data.license if i.card_data else '')
        for s in i.siblings:
            if s.rfilename.endswith('.litertlm'): print('   FILE',s.rfilename,s.size)
    except Exception as e: print('REPO',r,type(e).__name__)
print('LIST',[m.id for m in api.list_models(author='litert-community',limit=300) if any(k in m.id.lower() for k in ('qwen3','gemma-4','gemma3','smol','llama'))])
SYS="You are Pixie, a friendly voice assistant on Paras's phone. Talk like a friend: one to three short spoken sentences, no lists, no emojis. Often ask one short question back. If you are not sure of a fact, say so and suggest a web search. You cannot delete, send or change anything."
TALKS=[["Hi, how are you?","I'm bored and I keep opening Instagram","What can I do instead for 10 minutes?","I like the second one, why is it good?"],
["Should I buy a bike or keep using cabs in Bangalore?","My office is 12 km away","What are the downsides of the bike?","So what would you pick?"],
["Explain what machine learning is like I'm ten","Give me an example from a supermarket","What did I ask you first?"],
["My name is Paras and I had a bad day at work","My manager rejected my idea","How should I talk to him tomorrow?","What is my name?"],
["Who won the cricket match yesterday?","What is the capital of Australia?","How many legs do three dogs have?"],
["Yaar mujhe gym jaane ka mann nahi hai","Kal se shuru karun?"]]
for repo,f in [('Qwen/Qwen3-0.6B-GGUF','Qwen3-0.6B-Q8_0.gguf'),('unsloth/Qwen3-1.7B-GGUF','Qwen3-1.7B-Q4_K_M.gguf'),('unsloth/gemma-3-1b-it-GGUF','gemma-3-1b-it-Q4_K_M.gguf'),('unsloth/Qwen2.5-1.5B-Instruct-GGUF','Qwen2.5-1.5B-Instruct-Q4_K_M.gguf')]:
    try: m=Llama(hf_hub_download(repo,f),n_ctx=2048,verbose=False,n_threads=4)
    except Exception as e: print('=====',f,'ERR',str(e)[:150]); continue
    print('=====',f)
    for t in TALKS:
        h=[{'role':'system','content':SYS}]
        for u in t:
            h.append({'role':'user','content':u+(' /no_think' if 'Qwen3-' in f else '')}); b=time.time()
            a=m.create_chat_completion(h,max_tokens=90,temperature=0.6,top_p=0.9,top_k=20,repeat_penalty=1.1,seed=1)['choices'][0]['message']['content']
            a=a.replace('<think>','').replace('</think>','').strip(); h.append({'role':'assistant','content':a}); print('U:',u,'\nP:',a.replace('\n',' '),f'[{time.time()-b:.1f}s]')
        print('--')
    del m
