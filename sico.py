import sys,json,time,base64,io,re,subprocess,urllib.request,resource
from jinja2 import Template
from huggingface_hub import hf_hub_download
from screens import STEPS,W,H
name,repo,rev,f,mm=sys.argv[1:6]; import os; SC=float(os.environ.get('SC','1')); print('IMAGE SCALE',SC,int(W*SC),int(H*SC))
raw=urllib.request.urlopen('https://raw.githubusercontent.com/microsoft/Sico/main/evolution/model-evolver/sico-gui/prompts/system.j2').read().decode()
tpl=Template(raw); sysp=tpl.render(scale_factor=1000).strip()
if len(sysp)<200:
    mod=tpl.make_module({'scale_factor':1000})
    for k in dir(mod):
        mac=getattr(mod,k)
        if k[0]!='_' and callable(mac):
            for kw in ({'scale_factor':1000},{}):
                try: sysp=str(mac(**kw)).strip(); print('MACRO',k,kw,len(sysp)); break
                except Exception as x: print('macro',k,x)
        if len(sysp)>200: break
assert len(sysp)>200,'no system prompt'
print('SYSTEM PROMPT CHARS',len(sysp))
m=hf_hub_download(repo,f,revision=rev); p=hf_hub_download(repo,mm,revision=rev)
srv=subprocess.Popen(['./llama/llama-server','-m',m,'--mmproj',p,'-c','8192','-t','4','--port','8099','--jinja','--no-webui'],stdout=open('srv.log','w'),stderr=subprocess.STDOUT)
for i in range(120):
    try: urllib.request.urlopen('http://127.0.0.1:8099/health').read(); break
    except Exception: time.sleep(1)
good=0; times=[]; toks=[]
for goal,done,fn,want in STEPS:
    s=fn(); b=io.BytesIO(); (s.im if SC==1 else s.im.resize((int(W*SC),int(H*SC)))).save(b,'PNG')
    hist='\n'.join(f'Step {i+1}: {d}' for i,d in enumerate(done))
    body={'temperature':0,'max_tokens':600,'chat_template_kwargs':{'enable_thinking':True},'messages':[{'role':'system','content':sysp},{'role':'user','content':[{'type':'text','text':f'Task:\n{goal}\n\nHistory:\n{hist}\n'},{'type':'image_url','image_url':{'url':'data:image/png;base64,'+base64.b64encode(b.getvalue()).decode()}}]}]}
    t=time.time(); 
    try: r=json.load(urllib.request.urlopen(urllib.request.Request('http://127.0.0.1:8099/v1/chat/completions',json.dumps(body).encode(),{'Content-Type':'application/json'}),timeout=300))
    except Exception as e: print('ERR',goal,e); times.append(time.time()-t); continue
    dt=time.time()-t; times.append(dt); toks.append(r['usage']['completion_tokens']); msg=r['choices'][0]['message']; out=(msg.get('content') or '')+(' [[R]] '+msg['reasoning_content'] if msg.get('reasoning_content') else '')
    a=None; k=(re.findall(r'<tool_call>\s*(\{.*?\})\s*</tool_call>',out,re.S) or re.findall(r'\{[^{}]*"action_type"[^{}]*\}',out,re.S)); k=k[-1] if k else None
    if msg.get('tool_calls'): out+=' TC '+json.dumps(msg['tool_calls'])
    try: a=json.loads(k) if k else None
    except Exception: pass
    got='?'
    if a:
        ty=a.get('action_type')
        if ty in ('click','double_tap','long_press') and a.get('coordinate'):
            x,y=a['coordinate'][0]*W/1000,a['coordinate'][1]*H/1000
            inside=[i for i in s.items if i[1][0]<=x<=i[1][2] and i[1][1]<=y<=i[1][3]]; got=min(inside,key=lambda i:(i[1][2]-i[1][0])*(i[1][3]-i[1][1]))[0] if inside else f'nothing at {x:.0f},{y:.0f}'
        elif ty=='input_text': got='type:'+a.get('text','')
        elif ty=='status' or ty=='answer': got='done' if a.get('goal_status','complete')=='complete' else 'infeasible'
        else: got=str(ty)
    ok=any(got.lower().startswith(w.lower()) for w in want); good+=ok
    print('OK  ' if ok else 'MISS',f'{dt:.0f}s',goal,'|',done[-1],'->',got,'' if ok else f'WANT {want} RAW {out[-260:]!r}',flush=True)
peak=[l for l in open(f'/proc/{srv.pid}/status') if l.startswith(('VmHWM','RssAnon'))]
print('SCORE',name,good,len(STEPS),'avg s',round(sum(times)/len(times),1),'avg tokens out',sum(toks)//max(1,len(toks)),'mem',[x.split()[1] for x in peak],flush=True); srv.kill()
print(open('srv.log').read()[-600:] if good==0 else '')
