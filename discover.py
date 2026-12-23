import urllib.request,re,json,zipfile,io,subprocess
from huggingface_hub import HfApi,hf_hub_download
api=HfApi()
def files(r,pat='.'):
    try:
        i=api.model_info(r,files_metadata=True); print('REPO',r,i.sha,'gated',i.gated,'lic',(i.card_data or {}).get('license') if i.card_data else None)
        for s in i.siblings:
            if re.search(pat,s.rfilename) and (s.size or 0)>20000: print('   ',s.rfilename,s.size,s.lfs.sha256 if s.lfs else '-')
    except Exception as e: print('REPO',r,type(e).__name__,str(e)[:120])
files('Xylolabs/Sico-GUI-2B-GGUF','Q4_K_M|mmproj'); files('prithivMLmods/microsoft-Sico-GUI-2B-GGUF','Q4_K_M|mmproj'); files('bartowski/Sico-GUI-0.8B-GGUF','Q4_K_M|mmproj'); files('Xylolabs/Sico-GUI-0.8B-GGUF','Q4_K_M|mmproj'); files('bartowski/Sico-GUI-2B-GGUF','Q4_K_M|mmproj')
files('KittenML/kitten-tts-2-mini','onnx|npz|json'); files('KittenML/kitten-tts-2-pico','onnx|npz|json')
for q in ('embeddinggemma-2','embedding-gemma-2','sico'):
    for m in api.list_models(author='litert-community',search=q,limit=20): files(m.id,'litertlm|tflite')
print('=====CARD'); c=urllib.request.urlopen('https://huggingface.co/microsoft/Sico-GUI-2B/resolve/main/README.md').read().decode(); print(c[:16000])
print('=====EMBCARD')
for m in api.list_models(author='litert-community',search='embeddinggemma-2',limit=5):
    try: print(m.id); print(urllib.request.urlopen(f'https://huggingface.co/{m.id}/resolve/main/README.md').read().decode()[:3500])
    except Exception as e: print(e)
print('=====JAVAP')
P='com.google.ai.edge.litertlm.'
for ver in ('0.16.1','0.21.0'):
    u=f'https://dl.google.com/android/maven2/com/google/ai/edge/litertlm/litertlm-android/{ver}/litertlm-android-{ver}'
    z=zipfile.ZipFile(io.BytesIO(urllib.request.urlopen(u+'.aar').read())); open(ver+'.jar','wb').write(z.read('classes.jar'))
    print('=====',ver,[(i.filename,i.file_size) for i in z.infolist() if i.filename.endswith('.so')]); print(re.findall(r'minSdk\w+="?\d+"?',z.read('AndroidManifest.xml').decode()))
    pom=urllib.request.urlopen(u+'.pom').read().decode(); print(re.sub(r'\s+',' ',' '.join(re.findall('<dependency>.*?</dependency>',pom,re.S))))
    names=[n[:-6].replace('/','.') for n in zipfile.ZipFile(ver+'.jar').namelist() if n.endswith('.class') and 'mbedding' in n]; print('EMBEDDING CLASSES',names[:12])
    open(f'api-{ver}.txt','w').write(subprocess.run(['javap','-cp',ver+'.jar']+[P+k for k in ('EngineConfig','ConversationConfig','Conversation','Engine','SamplerConfig','ThinkingConfig','Backend$CPU','Backend$GPU','MessageCallback','Contents','Contents$Companion','Message','Message$Companion','Content$Text','Content$ImageBytes','Content$ImageFile','Content$AudioBytes','Content$AudioFile')],capture_output=True,text=True).stdout)
a,b=[set(l.strip() for l in open(f'api-{v}.txt')) for v in ('0.16.1','0.21.0')]
print('REMOVED IN 0.21.0'); [print('  -',x[:330]) for x in sorted(a-b)]
print('USED CTORS 0.21.0'); [print('  ',l.strip()[:420]) for l in open('api-0.21.0.txt') if re.search(r'public com\.google\.ai\.edge\.litertlm\.(EngineConfig|ConversationConfig|SamplerConfig|ThinkingConfig|Backend\$\w+)\(',l) or 'interface' in l or 'onMessage' in l or 'onDone' in l or 'onError' in l or 'cancelProcess' in l]
import litert_lm,importlib.metadata as md
print('PY',md.version('litert-lm-api')); print(litert_lm.Engine.__init__.__doc__); import inspect
for o in (litert_lm.Engine,litert_lm.EmbeddingEngine,litert_lm.Backend,litert_lm.Content,litert_lm.EmbeddingOptions):
    try: print(o.__name__,inspect.signature(o)); print([x for x in dir(o) if x[0]!='_'])
    except Exception as e: print(o,e)
