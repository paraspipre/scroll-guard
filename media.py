import time,resource,subprocess,difflib,litert_lm,urllib.request
from gtts import gTTS
from PIL import Image,ImageDraw
from huggingface_hub import hf_hub_download
from screens import font,chat
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
open('cat.jpg','wb').write(urllib.request.urlopen('https://huggingface.co/datasets/huggingface/documentation-images/resolve/main/pipeline-cat-chonk.jpeg').read())
Image.open('cat.jpg').convert('RGB').resize((768,512)).save('cat.jpg')
r=Image.new('RGB',(560,760),'white'); d=ImageDraw.Draw(r)
for i,(a,b) in enumerate([('SRI LAKSHMI STORES',''),('MG Road, Bengaluru',''),('Date 21/12/2026','Bill 4471'),('',''),('Toor dal 1kg','168.00'),('Amul milk 2 x 34','68.00'),('Tomato 0.5kg','22.50'),('Bread','45.00'),('',''),('TOTAL Rs','303.50'),('Paid by UPI','')]): d.text((40,40+i*60),a,font=font(28,i in(0,9)),fill='black'); d.text((400,40+i*60),b,font=font(28,i==9),fill='black')
r.save('receipt.png'); chat().im.save('chat.png')
c=Image.new('RGB',(600,400),'white'); d=ImageDraw.Draw(c); [d.ellipse((40+i*120,60,120+i*120,140),fill='red') for i in range(3)]; [d.rectangle((60+i*160,240,150+i*160,330),fill='blue') for i in range(2)]; c.save('shapes.png')
CL=[('hi','hi',None,'कल सुबह सात बजे मुझे जगा देना और दवाई की याद दिलाना','Wake me up at seven tomorrow morning and remind me about the medicine'),('hinglish','hi',None,'कल की meeting cancel हो गई है, please सबको message कर दो',"Tomorrow's meeting is cancelled, please message everyone"),('inden','en','co.in','Please book a cab to the airport at five thirty in the evening tomorrow','(same)')]
CMD=[('cmd1','hi',None,'पिक्सल को बोल दो मैं लेट हूँ','message|Pixel|...late'),('cmd2','hi',None,'यूट्यूब पे अरिजीत सिंह का गाना चलाओ','play|arijit'),('cmd3','en','co.in','Call mummy on WhatsApp','call|mummy'),('cmd4','hi',None,'मेरा आधार कार्ड दिखाओ','find|aadhaar'),('cmd5','en','co.in','I am feeling really bored today','chat')]
for n,l,tld,t,_ in CL+CMD:
    gTTS(t,lang=l,**({'tld':tld} if tld else {})).save(n+'.mp3'); subprocess.run(['ffmpeg','-y','-loglevel','error','-i',n+'.mp3','-ar','16000','-ac','1',n+'.wav'],check=True)
src=open('chat.py').read(); ns={}; i=src.index('SHOTS=['); exec(src[i:src.index('def ok(',i)],ns); i=src.index('K2="""'); exec(src[i:src.index('CASES+=[',i)] if 'CASES+=[' in src[i:] else src[i:src.index('CASES=[',i)],ns)
REQ='Turn what the person says into one phone command. If they only talk, ask for advice or ask for an explanation, reply chat. Reply with only the command.\nCommands:\n'+ns['K2']+'\nExamples:\n'+'\n'.join(f'{a} -> {b}' for a,b in ns['S2'])
mb=lambda:resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024
t=time.time()
with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),vision_backend=litert_lm.Backend.CPU(),audio_backend=litert_lm.Backend.CPU(),max_num_tokens=4096,max_num_images=1) as e:
    print('LOADED',round(time.time()-t,1),'s',mb(),'MB')
    def ask(parts,sys=None):
        b=time.time()
        with e.create_conversation(**({'messages':[{'role':'system','content':[{'type':'text','text':sys}]}]} if sys else {})) as c:
            try: a=''.join(y.get('text','') for y in c.send_message({'role':'user','content':parts})['content'])
            except Exception as x: a='ERR '+type(x).__name__+' '+str(x)[:300]
        return a.strip(),round(time.time()-b,1)
    I=lambda p:{'type':'image','path':p}; A=lambda p:{'type':'audio','path':p}; T=lambda s:{'type':'text','text':s}
    for p,q in [('cat.jpg','Describe this photo in two sentences.'),('receipt.png','List each item with its price as "item: price", then the total.'),('receipt.png','Do the items add up to the total? Which shop is it, and on which date?'),('shapes.png','How many red circles and how many blue squares are there?'),('chat.png','This is a phone screenshot. Who is the chat with, and what does the last message say?')]:
        a,s=ask([I(p),T(q)]); print('IMG',p,'|',q,'\n   ->',a.replace('\n',' / ')[:700],f'[{s}s] {mb()}MB',flush=True)
    for n,l,_,t0,en in CL:
        a,s=ask([A(n+'.wav'),T('Transcribe this speech exactly, in the language spoken.')]); print('AUD',n,'\n   said',t0,'\n   ->',a.replace('\n',' ')[:400],f'[{s}s] similarity {difflib.SequenceMatcher(None,a,t0).ratio():.2f} {mb()}MB',flush=True)
        a,s=ask([A(n+'.wav'),T('Translate this speech into English. Reply with only the translation.')]); print('   EN ->',a.replace('\n',' ')[:300],f'[{s}s] WANT {en}',flush=True)
    for n,l,_,t0,w in CMD:
        a,s=ask([A(n+'.wav')],REQ); print('CMD',t0,'->',a.replace('\n',' / ')[:160],f'[{s}s] WANT {w}',flush=True)
print('PEAK',mb(),'MB')
