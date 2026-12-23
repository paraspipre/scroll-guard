import json,os,subprocess,sys,wave,time
from vosk import Model,KaldiRecognizer,SetLogLevel
SetLogLevel(0)
names="nova milo juno leo coco ziggy pixie max kiki ruby oscar mango".split()
decoys=["what is the weather in bangalore today","they know what to do about the money","hey bro where are you going tonight","he told me to come over after lunch","i have to finish this report by monday","can you pass me the salt please","the movie was really good yesterday","hey man long time no see","okay so let us start the meeting now","she said no more coffee for me","yeah yeah i know that already","hello how are you doing","he may go to the market","hey listen to this song","we will meet at the metro station","my phone battery is very low"]
def speak(text,voice,f):
    if os.path.exists(f): return True
    if voice.startswith('g-'):
        from gtts import gTTS
        for i in range(3):
            try: gTTS(text,lang='en',tld=voice[2:]).save(f+'.mp3'); break
            except Exception as e: time.sleep(3)
        else: return False
        subprocess.run(['ffmpeg','-y','-loglevel','error','-i',f+'.mp3','-ar','16000','-ac','1',f],check=True)
    else:
        subprocess.run(['espeak-ng','-v',voice,'-s','150','-w',f+'.w',text],check=True)
        subprocess.run(['ffmpeg','-y','-loglevel','error','-i',f+'.w','-af','apad=pad_dur=0.6','-ar','16000','-ac','1',f],check=True)
    return True
voices=['g-co.in','g-com','g-co.uk','en-us','en-gb','en-us+f3','en-gb+m5']
os.makedirs('w',exist_ok=True)
def hear(model,name,f):
    r=KaldiRecognizer(model,16000,json.dumps(["hey "+name,"[unk]"])); r.SetWords(True)
    w=wave.open(f); out=[]
    while True:
        d=w.readframes(1600)
        if not d: break
        if r.AcceptWaveform(d): out.append(json.loads(r.Result()))
    out.append(json.loads(r.FinalResult()))
    confs=[min(x['conf'] for x in o['result'] if x['word'] in ('hey',name)) for o in out if ("hey "+name) in o.get('text','')]
    return max(confs) if confs else 0
for m in sys.argv[1:]:
    model=Model(m); print('==',m)
    for n in names:
        if model.vosk_model_find_word(n)<0: print(n,'not in vocabulary'); continue
        hit=[];bad=[]
        for v in voices:
            f=f'w/{n}-{v}.wav'
            if speak(f'hey {n}',v,f): hit.append(round(hear(model,n,f),2))
        for i,d in enumerate(decoys):
            for v in voices[:4]:
                f=f'w/d{i}-{v}.wav'
                if speak(d,v,f):
                    c=hear(model,n,f)
                    if c>0: bad.append((round(c,2),d[:25]))
        print(n,'heard',sum(h>0 for h in hit),'/',len(hit),hit,'false',len(bad),sorted(bad,reverse=True)[:4],flush=True)
