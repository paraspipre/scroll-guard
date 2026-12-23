import time,resource,difflib,traceback,subprocess
import numpy as np
import soundfile as sf
from kittenml import KittenTTS
from faster_whisper import WhisperModel
S=[('hi','कल सुबह सात बजे मुझे जगा देना और दवाई की याद दिलाना।'),('hi','आपका दोस्त पिक्सल व्हाट्सऐप पर संदेश भेज रहा है।'),('en','Your message to Pixel is ready. Should I send it now?'),('en','Kadai paneer from Anand Sweets costs two hundred and forty rupees.')]
w=WhisperModel('medium',device='cpu',compute_type='int8')
for repo in ('KittenML/kitten-tts-2-mini','KittenML/kitten-tts-2-pico'):
    for lang in ('hi','en'):
        try:
            m=None
            for kw in ({},{'lang':lang},{'language':lang}):
                try: m=KittenTTS(repo,**kw); break
                except TypeError: pass
            v=m.available_voices; print('=====',repo,lang,'voices',(v.get(lang) if isinstance(v,dict) else v)); voice=(v[lang] if isinstance(v,dict) else v)[0]; voice=voice['name'] if isinstance(voice,dict) else voice
        except Exception as x: print('=====',repo,lang,'ERR',type(x).__name__,str(x)[:300]); continue
        for i,(l,t) in enumerate(S):
            if l!=lang: continue
            b=time.time(); a=None
            for kw in ({},{'lang':lang},{'language':lang}):
                try: a=m.generate(t,voice=voice,**kw); break
                except TypeError: pass
                except Exception as x: print('ERR',type(x).__name__,str(x)[:300]); break
            if a is None: continue
            a=np.asarray(a).reshape(-1); dt=time.time()-b; n=len(a)/24000; f=f'o{i}.wav'; sf.write(f,a,24000)
            seg,_=w.transcribe(np.interp(np.arange(0,len(a)*16000//24000)*1.5,np.arange(len(a)),np.asarray(a,dtype='float32').reshape(-1)).astype('float32'),language=lang); got=' '.join(s.text for s in seg).strip()
            print(t,'\n  ->',got,'\n  seconds of speech',round(n,1),'made in',round(dt,1),'ratio',round(dt/n,2),'similar',round(difflib.SequenceMatcher(None,got.lower(),t.lower()).ratio(),2),flush=True)
from huggingface_hub import scan_cache_dir
[print('cached',r.repo_id,r.size_on_disk//1000000,'MB') for r in scan_cache_dir().repos]
print('peak MB (includes the transcriber)',resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024)
