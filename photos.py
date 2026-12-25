import json,time,re,random,io,zipfile,urllib.request,difflib,litert_lm
from PIL import Image,ImageDraw,ImageFont,ImageFilter
from huggingface_hub import hf_hub_download
G=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
random.seed(4)
R='/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf'; H='/usr/share/fonts/truetype/noto/NotoSansDevanagari-Regular.ttf'
def card(name,lines,size=(1000,640),color='#f4f1e6',px=36,font=R,desk=True):
    c=Image.new('RGB',size,color); d=ImageDraw.Draw(c); y=40
    for l in lines: d.text((50,y),l,fill='#1a1a1a',font=ImageFont.truetype(font,px)); y+=int(px*1.6)
    if desk:
        t=Image.effect_noise((1200,900),40).convert('RGB'); t=Image.blend(t,Image.new('RGB',t.size,'#7a5230'),.7)
        r=c.convert('RGBA').rotate(random.uniform(-7,7),expand=True,resample=Image.BICUBIC); r.thumbnail((1060,820)); t.paste(r,(60,40),r); c=t.filter(ImageFilter.GaussianBlur(.8))
    c.save(name+'.jpg',quality=88)
S='SPECIMEN FOR TESTING'
DOC=[('aadhaar card',['Government of India',S,'Test Person','DOB: 01/01/2000   MALE','0000 1111 2222','Unique Identification Authority of India']),
('pan card',['INCOME TAX DEPARTMENT   GOVT. OF INDIA',S,'TEST PERSON','01/01/2000','Permanent Account Number','ABCDE0000F']),
('driving licence',['UNION OF INDIA',S,'DRIVING LICENCE   KARNATAKA','DL No. KA00 20000000000','Name: TEST PERSON','Valid till 01-01-2040','Transport Department']),
('passport',['REPUBLIC OF INDIA   PASSPORT',S,'Passport No. A0000000','Surname PERSON','Given Name TEST','Place of Issue BENGALURU']),
('voter id',['ELECTION COMMISSION OF INDIA',S,'ELECTOR PHOTO IDENTITY CARD','ABC0000000','Name: Test Person']),
('marksheet',['STATE BOARD   STATEMENT OF MARKS',S,'Mathematics   91','Physics   84','Chemistry   79','Marks obtained 254 / 300   PASS']),
('ticket',['BOARDING PASS',S,'BLR to DEL   6E 0000','PNR ABC123   Seat 14C','Gate 7   Boarding 06:20']),
('bill',['SRI LAKSHMI STORES',S,'Tax Invoice 4471','Toor dal 168.00','Milk 68.00','GRAND TOTAL Rs 236.00']),
('resume',['TEST PERSON',S,'Curriculum Vitae','Work Experience','Data Analyst, Nimbus Retail','Skills: Python, SQL','Education: B.Tech']),
('insurance',['SAFE LIFE INSURANCE COMPANY',S,'Policy Number 00000000','Sum Insured Rs 5,00,000','Premium due every year'])]
OTH=[('menu','paneer',['SHARMA DHABA   MENU','Kadai Paneer   220','Butter Naan   40','Dal Makhani   180','Lassi   60']),('note','wifi',['WiFi name: Sunrise','WiFi password on the back','Ask at reception']),('poster','concert',['SUMMER CONCERT','Live at Cubbon Park','Saturday 7 pm','Free entry'])]
for n,l in DOC: card(n.replace(' ','_'),l)
for n,_,l in OTH: card(n,l)
card('hindi',['सूचना','कृपया यहाँ गाड़ी न लगाएँ','पार्किंग पीछे है'],font=H,px=54)
# real photos, chosen by the labels that people gave them
z=zipfile.ZipFile(io.BytesIO(urllib.request.urlopen('http://images.cocodataset.org/annotations/annotations_trainval2017.zip').read())); A=json.load(z.open('annotations/instances_val2017.json'))
cat={c['id']:c['name'] for c in A['categories']}; im={i['id']:i for i in A['images']}; best={}
for a in A['annotations']:
    k=cat[a['category_id']]; s=a['area']/(im[a['image_id']]['width']*im[a['image_id']]['height'])
    if .25<s<.7: best.setdefault(k,[]).append(a['image_id'])
WANT={'dog':'dog|puppy','cat':'cat|kitten','pizza':'pizza','car':'car|vehicle','motorcycle':'motorcycle|motorbike|bike','train':'train','airplane':'airplane|plane|aircraft','bird':'bird','horse':'horse','elephant':'elephant','cake':'cake','bicycle':'bicycle|bike','laptop':'laptop|computer','bus':'bus','boat':'boat|ship','sheep':'sheep|lamb','person':'person|man|woman|boy|girl|people|child','bed':'bed','sandwich':'sandwich|burger|food','teddy bear':'teddy|bear'}
PH=[]
for k,w in WANT.items():
    for i in best.get(k,[])[3:5]:
        urllib.request.urlretrieve(im[i]['coco_url'],f'coco{i}.jpg'); PH.append((k,w,f'coco{i}.jpg'))
SYS="""You look at one picture from a phone and write notes for searching. Reply with exactly three lines and nothing else.
KIND: one of aadhaar card, pan card, passport, driving licence, voter id, marksheet, ticket, bill, resume, insurance, screenshot, photo, other
TEXT: the most important printed words in the picture, at most 20 words, without numbers. Write none if there are no printed words.
SHOWS: 5 to 8 single words for the things, the place and the activity in the picture"""
CV="""ASHA RAO
Bengaluru, Karnataka  |  asha.rao@example.com  |  +91 90000 00001
SUMMARY
Data analyst with two years of experience in retail analytics and customer models.
WORK EXPERIENCE
Data Analyst, Nimbus Retail, Bengaluru                       June 2024 - present
- Built a churn model in PySpark that covers 1.2 million customers
- Cut the weekly reporting time from 9 hours to 40 minutes
- Runs campaign tests for loyalty members in six countries
Software Developer Intern, Coreline Systems, Pune            Jan 2023 - May 2023
- Wrote REST services in Java and Spring Boot
- Fixed 34 bugs and raised test coverage to 81 percent
SKILLS
Python, SQL, PySpark, Databricks, scikit-learn, XGBoost, Power BI, Java, Git
EDUCATION
B.Tech in Computer Science, Riverside Engineering College       2019 - 2023
CGPA 8.1 out of 10
PROJECTS
Store sales forecast with LightGBM, error of 6.8 percent on held-out weeks
Chat assistant for shop staff, built with LangGraph and a vector database
CERTIFICATES
Databricks Data Engineer Associate, 2025
LANGUAGES
English, Hindi, Kannada""".split('\n')
p=Image.new('RGB',(1400,1980),'white'); d=ImageDraw.Draw(p); y=90
for l in CV: d.text((90,y),l,fill='#111',font=ImageFont.truetype(R,25 if l.isupper() is False else 29)); y+=62
p.save('cv.png')
READ='Copy all printed text in this picture exactly, line by line, from top to bottom. Write only the text. Do not explain, correct or add anything.'
T=lambda s:{'type':'text','text':s}; I=lambda f:{'type':'image','path':f}
t=time.time()
with litert_lm.Engine(G,backend=litert_lm.Backend.CPU(),vision_backend=litert_lm.Backend.CPU(),max_num_images=1,max_num_tokens=4096) as e:
    print('loaded',round(time.time()-t),flush=True)
    def ask(parts,sys=None):
        b=time.time()
        with e.create_conversation(**({'messages':[{'role':'system','content':[T(sys)]}]} if sys else {})) as c: a=''.join(y.get('text','') for y in c.send_message({'role':'user','content':parts})['content']).strip()
        return a,time.time()-b
    DC=json.load(open('config.json'))['documents']
    def tag(x):
        x=re.sub(r'\s+',' ',x.lower())
        for d in DC:
            if any(y in x for y in d['text']) or (d.get('pattern') and re.search(d['pattern'],x) and any(y in x for y in d.get('with',[]))): return d['name'].lower()
        return ''
    TX='Copy the printed text in this picture, line by line. Write only the text. If there is no printed text, write only NONE.'
    TH='Now list 8 single English words, separated by commas, for the things, the place and the activity that this picture shows. Write only the words.'
    B1='Write search notes for this picture. First line: "Things:" and 8 single English words, separated by commas, for what it shows. After that: "Text:" and a copy of the printed text in it, or NONE. Write nothing else.'
    def two(f):
        b=time.time()
        with e.create_conversation() as c:
            g=lambda p:''.join(y.get('text','') for y in c.send_message({'role':'user','content':p})['content']).strip()
            x=g([I(f),T(TX)]); o=g([T(TH)])
        return ('' if re.fullmatch(r'(?i)none\.?',x) else x),o,time.time()-b
    def one(f):
        a,s=ask([I(f),T(B1)]); m=re.split(r'(?i)\**text:\**',a,maxsplit=1); x=m[1].strip() if len(m)>1 else ''
        return ('' if re.match(r'(?i)none',x) else x),re.sub(r'(?i)\**things:\**','',m[0]).strip(),s
    for name,fn in (('TWO TURNS',two),('ONE TURN',one)):
        tm=[]; r=dict(doc=0,text=0,photo=0,falsedoc=0,madeup=0)
        for n,_ in DOC: x,o,s=fn(n.replace(' ','_')+'.jpg'); tm.append(s); g=tag(x)==n; r['doc']+=g; g or print('MISS DOC',n,'got',tag(x),'|',x[:200].replace('\n',' / '),'|',o[:80],flush=True)
        for n,w,_ in OTH: x,o,s=fn(n+'.jpg'); tm.append(s); g=w in (x+' '+o).lower().replace('-',''); r['text']+=g; r['falsedoc']+=bool(tag(x)); g or print('MISS TEXT',n,x[:150],flush=True)
        x,o,s=fn('hindi.jpg'); print('HINDI',x.replace('\n',' / ')[:160],'|',o[:100],flush=True)
        for k,w,f in PH:
            x,o,s=fn(f); tm.append(s); g=bool(re.search(r'\b('+w+r')s?\b',o.lower())); r['photo']+=g; r['falsedoc']+=bool(tag(x)); r['madeup']+=len(x)>60
            if not g or tag(x): print('MISS PHOTO',k,f,'|',o[:120],'|',x[:80].replace('\n',' / '),flush=True)
        print(name,r,'of',len(DOC),len(OTH),len(PH),'| seconds',round(sum(tm)/len(tm),1),'longest',round(max(tm)),flush=True)
    if 0: pass
    import sys; sys.exit()
    W=lambda s:re.findall(r'[\w.@+]+',s.lower()); true=W(' '.join(CV))
    for n in (1,2,3,4):
        out=[]; s=0; h=1980/n
        for i in range(n):
            p.crop((0,max(0,int(i*h)-(40 if i else 0)),1400,int((i+1)*h))).save('band.png'); a,x=ask([I('band.png'),T(READ)]); out.append(a); s+=x
        got=W(' '.join(out)); m=sum(b.size for b in difflib.SequenceMatcher(None,true,got,autojunk=False).get_matching_blocks()); nums=[x for x in true if re.search(r'\d',x)]
        print(f'RESUME in {n} parts: words found {m}/{len(true)}, words that are not there {sum(x not in true for x in got)}, figures {sum(x in got for x in nums)}/{len(nums)} [{s:.0f}s]',flush=True)
        if n in (1,3): print('   ',' / '.join(out).replace('\n',' / ')[:900],flush=True)
