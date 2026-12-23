from huggingface_hub import HfApi
import urllib.request,re,zipfile,io,subprocess
x=urllib.request.urlopen('https://dl.google.com/android/maven2/com/google/ai/edge/litertlm/litertlm-android/maven-metadata.xml').read().decode()
v=re.findall('<version>(.*?)</version>',x); print('ANDROID VERSIONS',v)
api=HfApi(); r='litert-community/gemma-4-E2B-it-litert-lm'
for c in api.list_repo_commits(r)[:25]: 
    try:
        s=[y for y in api.model_info(r,revision=c.commit_id,files_metadata=True).siblings if y.rfilename=='gemma-4-E2B-it.litertlm']
        print(c.commit_id,c.created_at.date(),c.title[:70],s[0].size if s else None,s[0].lfs.sha256 if s else None)
    except Exception as e: print(c.commit_id,type(e).__name__)
for ver in ('0.16.1',v[-1]):
    b=urllib.request.urlopen(f'https://dl.google.com/android/maven2/com/google/ai/edge/litertlm/litertlm-android/{ver}/litertlm-android-{ver}.aar').read()
    z=zipfile.ZipFile(io.BytesIO(b)); open(f'{ver}.jar','wb').write(z.read('classes.jar')); print('=====',ver,len(b),[ (i.filename,i.file_size) for i in z.infolist() if i.filename.endswith('.so')])
    print(re.findall('minSdk\w+="?\d+"?',z.read('AndroidManifest.xml').decode()))
    p='com.google.ai.edge.litertlm.'
    print(subprocess.run(['javap','-cp',f'{ver}.jar']+[p+k for k in ('EngineConfig','ConversationConfig','Conversation','Engine','SamplerConfig','ThinkingConfig','Backend$CPU','Backend$GPU')],capture_output=True,text=True).stdout)
    print(urllib.request.urlopen(f'https://dl.google.com/android/maven2/com/google/ai/edge/litertlm/litertlm-android/{ver}/litertlm-android-{ver}.pom').read().decode()[-1500:])
