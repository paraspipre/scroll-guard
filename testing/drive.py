"""Drives the real app on an emulator. The feeds are stand-ins, so this checks the guard, not Instagram, YouTube or X."""
import os, re, subprocess, time, xml.etree.ElementTree as ET
PKG='com.paras.scrollguard'; SVC=f'{PKG}/{PKG}.GuardService'; OUT='results'; os.makedirs(OUT,exist_ok=True)
IG,YT,X='com.instagram.android','com.google.android.youtube','com.twitter.android'
BR='com.brave.browser'; FOOD='in.swiggy.android'
report=[]
def adb(*a,timeout=60):
    try: return subprocess.run(['adb',*a],capture_output=True,text=True,timeout=timeout,errors='replace').stdout
    except subprocess.TimeoutExpired: return ''
def sh(c,timeout=60): return adb('shell',c,timeout=timeout)
def check(name,ok,extra=''):
    line=f"{'PASS' if ok else 'FAIL'}  {name}  {extra}"; print(line,flush=True); report.append(line); return ok
def shot(n):
    with open(f'{OUT}/{n}.png','wb') as f: subprocess.run(['adb','exec-out','screencap','-p'],stdout=f)
def log(): return adb('logcat','-d','-v','raw','-s','GuardTrace:I','FakeFeed:I')
def clear(): adb('logcat','-b','main','-c')  # Only our own notes. Clearing everything would hide crashes.
def wait(rx,secs=15):
    end=time.time()+secs
    while time.time()<end:
        m=re.findall(rx,log())
        if m: return m[-1]
        time.sleep(.5)
    return None
def tap(x,y): sh(f'input tap {x} {y}')
def press(label,secs=8):
    m=wait(r'button \['+re.escape(label)+r'\] (\d+) (\d+)',secs)
    if m: time.sleep(.4); tap(*m)
    return bool(m)
def swipe(): sh('input swipe 540 1500 540 600 120')
def ui():
    sh('uiautomator dump /sdcard/u.xml',30)
    try: return ET.fromstring(sh('cat /sdcard/u.xml'))
    except ET.ParseError: return ET.Element('x')
def click(text,tries=9):
    for i in range(tries):
        for n in ui().iter('node'):
            if (n.get('text') or '').lower()==text.lower():
                a=list(map(int,re.findall(r'\d+',n.get('bounds')))); 
                if a[3]-a[1]>20: tap((a[0]+a[2])//2,(a[1]+a[3])//2); return True
        if i>0: sh('input swipe 540 1500 540 900 300')
        time.sleep(1)
    return False
def feature(name):
    sh(f'am start -n {PKG}/.MainActivity --activity-clear-task'); time.sleep(2.5); return click(name)
def flip(name):
    for i in range(6):
        for n in ui().iter('node'):
            if n.get('class')=='android.widget.Switch' and n.get('content-desc')==name:
                a=list(map(int,re.findall(r'\d+',n.get('bounds'))))
                if a[3]-a[1]>60: tap((a[0]+a[2])//2,(a[1]+a[3])//2); time.sleep(1.5); return True
        sh('input swipe 540 1500 540 900 300'); time.sleep(.8)
    return False
def has(text): return any(text in (n.get('text') or '') for n in ui().iter('node'))
def prefs(**kw):
    base={'consent_version':4,'testing':True,'late_night':False,'daily_minutes':300}; base.update(kw)
    r=''.join(f'<boolean name="{k}" value="{str(v).lower()}"/>' if isinstance(v,bool) else f'<long name="{k}" value="{v}"/>' if k.endswith('until') else f'<int name="{k}" value="{v}"/>' if isinstance(v,int) else f'<string name="{k}">{v}</string>' for k,v in base.items())
    sh('settings delete secure enabled_accessibility_services'); sh(f'am force-stop {PKG}')
    open('p.xml','w').write(f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>{r}</map>")
    adb('push','p.xml','/data/local/tmp/p.xml'); sh('chmod 644 /data/local/tmp/p.xml')
    sh(f'run-as {PKG} sh -c "mkdir -p shared_prefs; cat /data/local/tmp/p.xml > shared_prefs/scrollguard.xml"')
    for a in (IG,YT,X,BR,FOOD): sh(f'am force-stop {a}')
    sh('input keyevent HOME'); clear()
    sh(f'settings put secure enabled_accessibility_services {SVC}'); sh('settings put secure accessibility_enabled 1')
    return wait('service on',20)
def openapp(a): sh(f'am start -n {a}/fakefeed.FeedActivity')
def crashes(): return adb('logcat','-d','-b','crash')
sh('cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural'); time.sleep(5)
allcrash=''
PART=os.environ.get('PART','app')
REAL='qwen3-nothink-int4.litertlm'
# --- App screens and the real model download ---
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(3); shot('01-welcome')
check('agree button',click('I understand and agree')); time.sleep(1.5); shot('02-today')
sh('settings put secure x 1')
adb('logcat','-c')
base=f'/sdcard/Android/data/{PKG}/files'; M='qwen3-nothink-int4.litertlm'
def size(n):
    v=sh(f'stat -c %s {base}/{n} 2>/dev/null').strip(); return int(v) if v.isdigit() else 0
check('download button',click('Download')); time.sleep(6); shot('03-downloading')
a=size(M+'.part') or size(M); time.sleep(3); b=size(M+'.part') or size(M)
check('bytes arrive',b>a or size(M)>0,f'{a} then {b}')
if not size(M):
    sh(f'am force-stop {PKG}'); kept=size(M+'.part'); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2); shot('04-after-kill')
    click('Download'); time.sleep(2); check('resume after app killed',size(M+'.part')>=kept>0 or size(M)>0,f'kept {kept}')
end=time.time()+420
while time.time()<end and not size(M): time.sleep(5)
check('model saved',size(M)>3e8,str(size(M)))
if PART=='app':
    sh(f'am force-stop {PKG}'); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2)
    check('model not asked for again',not has('Get the AI model')); shot('05-today-ready')
    sh('input swipe 540 1700 540 700 300'); time.sleep(1); shot('05-home-list')
    for i,f in enumerate(('Stop doomscrolling','Block adult content','Pixie assistant','Jobs','Find my files','Scam check','AI server','Lab')):
        ok=feature(f); time.sleep(1.5); shot(f'06-page-{i}'); t=sh('dumpsys activity activities | grep -m1 topResumedActivity'); check(f'{f} has its own page',ok and 'MainActivity' not in t and PKG in t,t)
    feature('Stop doomscrolling'); time.sleep(1); check('rules open',click('Rules')); time.sleep(1.5); shot('06-rules')
    for i in range(3): sh('input swipe 540 1700 540 500 300'); time.sleep(.8); shot(f'07-rules-{i}')
    feature('Stop doomscrolling'); time.sleep(1); check('saved posts open',click('Saved posts')); time.sleep(1.5); shot('08-saved')
    sh(f'am start -n {PKG}/.MainActivity --activity-clear-task'); time.sleep(2); check('switch: Scam check goes off',flip('Scam check') and 'feature SCAM on=false' in log()+sh('run-as '+PKG+' cat shared_prefs/scrollguard.xml') or 'feature_scam" value="false' in sh('run-as '+PKG+' cat shared_prefs/scrollguard.xml')); shot('08-switched')
    feature('Scam check'); time.sleep(1.5); shot('08-off-page'); check('switch: the page says so',has('This is switched off')); check('switch: on again',click('Switch it on')); time.sleep(1.5); check('switch: the page is back',has('What did they say?'))
    sh(f'am start -n {PKG}/.MainActivity --es tab SETTINGS --activity-clear-task'); time.sleep(2); click('Add widget to home screen'); time.sleep(3); shot('09-widget-dialog')
    if not (click('Add to home screen',2) or click('Add automatically',1)): click('Add',1)
    time.sleep(3); sh('input keyevent HOME'); time.sleep(3); shot('10-widget')
    sh(f'am start -n {PKG}/.VoiceActivity'); time.sleep(3); shot('11-voice-permission'); sh('input keyevent BACK'); sh(f'pm grant {PKG} android.permission.RECORD_AUDIO')
    sh(f'am force-stop {PKG}'); sh(f'am start -n {PKG}/.VoiceActivity'); time.sleep(4); shot('12-voice'); sh('input keyevent BACK')
    # Keep the model through a reinstall: save a copy, lose the model, choose the copy
    sh(f'am start -n {PKG}/.MainActivity --es tab SETTINGS --activity-clear-task'); time.sleep(2); check('save a copy button',click('Save the feed model to Downloads',12))
    c='/sdcard/Download/PixieAI-model.litertlm'; end=time.time()+60
    while time.time()<end and '347251840' not in sh(f'stat -c %s {c}'): time.sleep(2)
    check('copy is in Downloads','347251840' in sh(f'stat -c %s {c}')); time.sleep(2)
    sh(f'rm {base}/{M}'); sh(f'am start -n {PKG}/.MainActivity --activity-clear-task'); time.sleep(2); check('choose file button',click('Choose file')); time.sleep(3); shot('08-choose-file')
    if not click('PixieAI-model.litertlm',3): click('Downloads',2); time.sleep(2); click('PixieAI-model.litertlm',3)
    end=time.time()+60
    while time.time()<end and size(M)!=347251840: time.sleep(2)
    check('chosen file works',size(M)==347251840,str(size(M)))
    for name in ('Your week','Buddy','Scam check','Setup guide','Privacy','Plans','Report a problem'):
        if name in ('Your week','Buddy'): feature('Stop doomscrolling'); time.sleep(1.5)
        else: sh(f'am start -n {PKG}/.MainActivity{"" if name=="Scam check" else " --es tab SETTINGS"} --activity-clear-task'); time.sleep(2)
        click(name); time.sleep(2.5); shot('13-'+name.lower().replace(' ','-'))
        check(f'{name} opens','MainActivity' not in sh('dumpsys activity activities | grep -m1 topResumedActivity') and PKG in sh('dumpsys activity activities | grep -m1 topResumedActivity'))
    sh('am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "KYC-expired-share-OTP" -n '+PKG+'/.ScamActivity --activity-clear-task'); time.sleep(2.5); shot('14-scam-found'); check('scam: shared message flagged',has('Fake KYC'))
    sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS'); sh(f'cmd role add-role-holder android.app.role.CALL_SCREENING {PKG}'); sh('input keyevent HOME')
    adb('emu','gsm','call','5551234567'); time.sleep(5); shot('15-call'); adb('emu','gsm','cancel','5551234567')
    check('unknown caller warning','Unknown caller' in sh('dumpsys notification --noredact | grep -i "unknown caller" | head -3'))
    sh(f'am start -n {PKG}/.MainActivity --es tab SETTINGS --activity-clear-task'); time.sleep(2.5); shot('16-settings')
    allcrash+=crashes()

if PART=='app':
    # --- The real model on fixed examples ---
    prefs(); openapp(IG); got=wait(r'sample \[Bhai.*',300); L=log(); open(f'{OUT}/log-model.txt','w').write(L)
    good=re.findall(r'sample \[(?:3 stretches|How compound|Easy paneer|Learn Python)[^\]]*\] raw=\[(\w+)',L)
    check('model labels examples',bool(got) and 'works=true' in L); check('model keeps every good example',len(good)>=4 and all(x in ('teach','useful','null') for x in good) and good.count('null')<=1,str(good)); print(L,flush=True)
if PART=='focus':
    # --- Purpose buttons ---
    for app,label,expect in [(IG,'Learn something','tab Reels'),(IG,'Reply to someone','tab Message'),(IG,'Look something up','tab Search'),
                             (YT,'Learn something','tab Shorts'),(YT,'Look something up','tab Search'),(X,'Reply to someone','tab Direct'),(X,'Look something up','tab Search')]:
        n=app.split('.')[-1] if app!=IG else 'instagram'
        if n=='android': n='x'
        on=prefs(); openapp(app)
        card=wait(r'card \[What are you here for\?\]'); time.sleep(.6)
        if label=='Learn something': shot(f'20-{n}-purpose')
        ok=press(label); r=wait(expect,8); time.sleep(.5); shot(f'21-{n}-{label.split()[0].lower()}')
        check(f'{n}: {label}',bool(on and card and ok and r),str(re.findall(r'open .*',log())[-1:]))
    prefs(); openapp(IG); wait('card'); press('Nothing, take me out'); time.sleep(2)
    check('take me out',IG not in sh('dumpsys activity activities | grep -m1 topResumedActivity'))

# --- Watching, skipping, limits ---
for app,n,tab in [v for v in [(IG,'instagram','Reels'),(YT,'youtube','Shorts'),(X,'x',None)] if PART==v[1]]:
    prefs(feed_limit=5,friction=False,quiz=False); openapp(app); wait('card'); wait(r'sample \[Bhai',150)
    press('Just scroll a little'); hint=wait(r'label \[(.*will end after.*)\]',8)
    if tab:
        w=sh('wm size'); W,H=map(int,re.findall(r'(\d+)x(\d+)',w)[-1])
        i={'instagram':2,'youtube':2}[n]; cnt={'instagram':4,'youtube':3}[n]
        nav=H-65
        time.sleep(4); tap(int(W*(i+.5)/cnt),nav-70)
    time.sleep(4); shot(f'30-{n}-feed')
    kept=0; ended=None; end=time.time()+420
    while time.time()<end and not ended:
        swipe(); time.sleep(2.2); L=log()
        # Like a person who stops to read: rest on a post the rules did not judge, until the model has answered once.
        if 'model answer=' not in L and not re.search(r'verdict|card \[',L[L.rfind('\npage '):]):
            rest=time.time()+25
            while time.time()<rest and 'model answer=' not in L: time.sleep(1.5); L=log()
            print('RESTED',round(25-(rest-time.time())),'s',L[L.rfind('\npage '):][:200].replace('\n',' | '))
        m=re.findall(r'button \[Keep looking\] (\d+) (\d+)',L)
        if L.count('card [Nothing good')>kept and m: kept+=1; time.sleep(.6); tap(*m[-1]); time.sleep(1)
        ended=re.search(r"card \[(You're all caught up)\]",log())
    L=log(); shot(f'31-{n}-end')
    check(f'{n}: says what happens',bool(hint),str(hint)); check(f'{n}: counts posts','label [Post' in L)
    check(f'{n}: skips junk','Skipped: junk' in L); check(f'{n}: skips ads','Skipped: ad' in L)
    ms=[int(x) for x in re.findall(r'model answer=(?!null)\w+ ms=(\d+)',L)]
    check(f'{n}: model answers',bool(ms),f"answers={re.findall('model answer=([A-Z]+|null)',L)[:8]} ms={ms[:8]}")
    check(f'{n}: feed ends',bool(ended)); open(f'{OUT}/log-{n}.txt','w').write(L)
    clear(); press_ok=False
    if ended:
        m=re.findall(r'button \[5 more, then stop\] (\d+) (\d+)',L)
        if m:
            tap(*m[-1]); time.sleep(1); again=None; looked=0; end=time.time()+420
            while time.time()<end and not again:
                swipe(); time.sleep(2.2); k=re.findall(r'button \[Keep looking\] (\d+) (\d+)',log())
                if len(k)>looked: looked=len(k); time.sleep(.6); tap(*k[-1]); time.sleep(1)
                again=re.search(r"card \[You're all caught up\]",log())
            check(f'{n}: 5 more, then stops again',bool(again) and '5 more' not in log(),' | '.join(log().splitlines()[-6:])[:300])
allcrash+=crashes()

if PART=='focus':
    # --- Focus stays closed, with useful exits ---
    now=int(sh('date +%s'))*1000
    for app,n in [(IG,'instagram'),(YT,'youtube'),(X,'x')]:
        prefs(focus_until=now+3600000,intent_check=False,goal='Python'); openapp(app); time.sleep(3)
        if app!=X:
            w=sh('wm size'); W,H=map(int,re.findall(r'(\d+)x(\d+)',w)[-1]); cnt=4 if app==IG else 3
            tap(int(W*2.5/cnt),2265)
        c=wait(r'card \[Focus is on\]',10); time.sleep(.7); shot(f'40-{n}-focus'); check(f'{n}: focus closes feed',bool(c))
        if app==X:
            check('x: focus opens messages',press('Open messages') and bool(wait('tab Direct',6)))
            time.sleep(4); check('x: messages stay open',log().count('card [Focus is on]')==1,str(log().count('card [Focus is on]'))); shot('41-x-messages'); clear(); sh('input tap 100 2265'); r=wait(r'card \[Focus is on\]',20); shot('41-x-focus-again'); print(log(),flush=True); check('x: focus closes feed again',bool(r))
    prefs(paused_until=now+3600000); openapp(IG); time.sleep(5); check('pause: no card','card [' not in log())
    # --- Leaving by Home must not leave a card on the launcher ---
    prefs(); openapp(IG); wait('card'); sh('input keyevent HOME'); time.sleep(4); shot('50-home-after-card')
if PART=='quiz':
    # --- Quiz ---
    prefs(intent_check=False,friction=False,finite_feed=False); openapp(YT); wait(r'sample \[Bhai',150)
    W,H=map(int,re.findall(r'(\d+)x(\d+)',sh('wm size'))[-1]); tap(int(W*2.5/3),2265); q=None; end=time.time()+420
    while time.time()<end and not q:
        time.sleep(9.5 if 'verdict LEARNING' in log()[-60:] else 2); swipe(); q=re.search(r'card \[One quick question',log())
    time.sleep(25); shot('60-quiz'); L=log(); open(f'{OUT}/log-quiz.txt','w').write(L)
    check('quiz appears',bool(q),str(re.findall(r'(?:card|button) \[.*?\]',L)[-6:]))
if PART=='adult':
    CARD=r"card \[(You're not allowed to watch this)\]"
    def page(url,text='Hello',typed=''):
        clear(); sh(f"am start -n {BR}/fakefeed.FeedActivity -a android.intent.action.VIEW -d 'https://{url}' --es text '{text}'"+(f" --es typed '{typed}'" if typed else ''))
    prefs(); openapp(BR); time.sleep(3)
    page('www.pornhub.com/view'); c=wait(CARD,8); time.sleep(.5); shot('70-browser-block'); time.sleep(2); L=log()
    check('browser: adult site blocked and went back',bool(c) and L.rfind('url example.com/start')>L.find('url www.pornhub'),str(re.findall('url .*',L)))
    press('OK'); time.sleep(3); clear(); page('www.xvideos.com/a'); wait(CARD,8); time.sleep(3)
    check('browser: second time opens a clean page','url www.google.com' in log(),str(re.findall('url .*',log())))
    prefs(); openapp(BR); time.sleep(2)
    for name,u,t,ty,bad in [('adult search',"www.google.com/search",'Results','sexy video',True),('page full of adult text','stories.example/x','desi sex story one|hot bhabhi story two|viral mms story three','',True),
                         ('help page','health.example/help','How to quit porn addiction|Recovery steps','quit porn addiction',False),('normal page','www.essex.ac.uk/study','University of Essex|Courses','biology courses',False),('one mention in the news','news.example/a','Police act on leaked mms|Weather today|Cricket','',False)]:
        page(u,t,ty); c=wait(CARD,6); check('browser: '+name,bool(c)==bad)
        if c: press('OK'); time.sleep(2.5)
        prefs(); openapp(BR); time.sleep(2)
    page('pictures.example/x'); c=wait(CARD,20); check('browser: adult picture blocked',bool(c),str(re.findall('picture .*',log()))[:200]); shot('71-picture-block')
    prefs(paused_until=int(sh('date +%s'))*1000+3600000); openapp(BR); time.sleep(2); page('xnxx.com'); check('blocked even while paused',bool(wait(CARD,8)))
    prefs(block_adult=False); openapp(BR); time.sleep(2); page('xnxx.com'); check('off means off',not wait(CARD,6))
    prefs(); openapp(BR); time.sleep(3); page('photos.example/a'); time.sleep(6); L=log(); check('ordinary screen passes the picture check',bool(re.findall(r'picture score=0\.[0-4]\d',L)) and 'card' not in L,str(re.findall('picture .*',L))[:200])
    prefs(intent_check=False); openapp(YT); time.sleep(2); clear(); L=''; end=time.time()+40
    while time.time()<end and 'adult passed' not in L: swipe(); time.sleep(3); L=log()
    shot('72-youtube-home'); check('youtube home: scrolls past adult title','adult passed' in L)
    clear(); sh(f"am start -n {YT}/fakefeed.FeedActivity --es watch 'Sexy video uncut'"); c=wait(CARD,10); time.sleep(2); check('youtube video: goes back',bool(c) and 'left video' in log())
    clear(); press('OK',1); time.sleep(3); clear(); sh(f"am start -n {YT}/fakefeed.FeedActivity --es watch 'Python course'"); time.sleep(6); check('youtube video: normal one stays','left video' not in log())
    prefs(intent_check=False); sh(f'am start -n {YT}/fakefeed.FeedActivity --ez dense true'); c=wait(r'(adult page left)',45); shot('74-youtube-dense'); check('youtube: page full of it is left',bool(c) and press('Take me out',3))
    prefs(intent_check=False,friction=False,feed_limit=20); openapp(IG); wait(r'sample \[Bhai',150); clear(); L=''; end=time.time()+120
    while time.time()<end and not ('verdict ADULT' in L and 'verdict JUNK' in L and 'verdict AD\n' in L and 'verdict LEARNING' in L): swipe(); time.sleep(3); L=log()
    shot('73-instagram-home'); open(f'{OUT}/log-ighome.txt','w').write(L)
    check('instagram home: counts posts','label [Post' in L); check('instagram home: skips junk','Skipped: junk' in L); check('instagram home: skips ads','Skipped: ad' in L)
    check('instagram home: passes adult',"cover [You're not allowed" in L); check('instagram home: keeps learning','verdict LEARNING' in L)
    n=[int(x) for x in re.findall(r'label \[Post (\d+)',L)]; check('instagram home: count rises',len(set(n))>=2,str(n))
if PART=='pixie':
    from PIL import Image,ImageDraw
    def paper(name,lines,color='white'):
        im=Image.new('RGB',(1000,640),color); g=ImageDraw.Draw(im)
        from PIL import ImageFont
        f=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf',40)
        for i,l in enumerate(lines): g.text((50,60+i*80),l,fill='black',font=f)
        im.save(name)
    paper('IMG_1001.jpg',['SAMPLE FOR TESTING','Government of India','Name: Test Person','DOB: 01/01/2000','0000 1111 2222'])
    paper('IMG_1002.jpg',['SAMPLE FOR TESTING','INCOME TAX DEPARTMENT','Permanent Account Number'])
    paper('IMG_1003.jpg',['Grocery list','tomatoes onions paneer'])
    paper('Screenshot_1.png',['Settings screen','battery'],'lightgrey')
    import urllib.request
    urllib.request.urlretrieve('https://huggingface.co/datasets/huggingface/documentation-images/resolve/main/pipeline-cat-chonk.jpeg','cat.jpg'); Image.open('cat.jpg').convert('RGB').resize((768,512)).save('IMG_1004.jpg')
    urllib.request.urlretrieve('http://images.cocodataset.org/val2017/000000039769.jpg','IMG_1005.jpg')
    cv=Image.new('RGB',(1240,1754),'white'); g=ImageDraw.Draw(cv); from PIL import ImageFont
    for i,l in enumerate(['ASHA RAO','asha.rao@example.com   +91 90000 00001   Pune','','WORK EXPERIENCE','Data Analyst, Nimbus Retail, June 2024 to present','- Built a churn model in PySpark','','SKILLS','Python, SQL, PySpark, Power BI','','EDUCATION','B.Tech in Computer Science, 2023']): g.text((90,90+i*60),l,fill='black',font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',28))
    cv.save('asha-resume.pdf',resolution=150)
    sh('mkdir -p /sdcard/Pictures/Screenshots /sdcard/Documents')
    for f in ('IMG_1001.jpg','IMG_1002.jpg','IMG_1003.jpg','IMG_1004.jpg','IMG_1005.jpg'): adb('push',f,'/sdcard/Pictures/')
    adb('push','Screenshot_1.png','/sdcard/Pictures/Screenshots/')
    Image.open('IMG_1003.jpg').save('rent-agreement.pdf'); adb('push','rent-agreement.pdf','/sdcard/Documents/'); adb('push','asha-resume.pdf','/sdcard/Documents/')
    sh('cmd media_session volume --help >/dev/null; content call --method scan_volume --uri content://media --arg external_primary'); time.sleep(4)
    sums=lambda: sh('find /sdcard/Pictures /sdcard/Documents -type f | sort | xargs md5sum')
    before=sums(); check('test files are there',before.count('/sdcard')>=5,str(before.count('/sdcard')))
    got=sh(f'dumpsys package {PKG}'); check('no write or manage permission requested',not re.search('WRITE_EXTERNAL_STORAGE|MANAGE_EXTERNAL_STORAGE|MANAGE_MEDIA|WRITE_MEDIA',got))
    prefs(); M='gemma-4-e2b-talk.litertlm'
    sh(f'am start -n {PKG}/.MainActivity --activity-clear-task'); time.sleep(2); click('Download 2.6 GB'); end=time.time()+420
    while time.time()<end and not size(M): time.sleep(5)
    check('model saved',size(M)==2588147712)
    def pix(): return feature('Pixie assistant')
    sh(f'settings delete secure enabled_accessibility_services'); check('Pixie page opens',pix()); time.sleep(1.5); shot('80-pixie'); check('files page opens',feature('Find my files')); time.sleep(1.5); shot('80-files')
    check('asks for photos',click('Allow reading photos')); time.sleep(2); shot('81-permission')
    check('allowed',click('Allow all',3) or click('ALLOW ALL',2) or click('Allow',2)); r=wait(r'finder done \((\d+), (\d+)\)',700); print('seconds for each picture',[round(int(x)/1000) for x in re.findall(r'look ms=(\d+)',log())],re.findall(r'notes (.*)',log()),flush=True); shot('81-read'); check('all pictures read',bool(r) and r[0]==r[1] and int(r[0])>=4,str(r))
    click('Choose a folder'); time.sleep(3); shot('82-folder'); ok=click('Use this folder',4); time.sleep(2); clear(); ok=ok and click('Allow',4); r=wait(r'finder done \((\d+), (\d+)\)',300); check('folder read too',ok and bool(r) and r[0]==r[1],str(r))
    TOP='dumpsys activity activities | grep -m1 topResumedActivity'
    def say(t,secs=12): clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say '{t}'"); r=wait(r'reply (\[.*)',secs); time.sleep(2.5); return r or '',sh(TOP)
    r,top=say('find my aadhaar card'); shot('83-aadhaar'); check('finds the Aadhaar sample','Here it is' in r and 'content://media' in r and PKG not in top,r+top)
    sh('input keyevent HOME'); r,top=say('open my pan card'); check('finds the PAN sample','Here it is' in r,r)
    sh('input keyevent HOME'); r,top=say('show screenshots'); check('finds screenshots','Here it is' in r or 'choices=' in r and 'choices=0' not in r,r)
    sh('input keyevent HOME'); r,top=say('find photo of paneer'); check('finds a picture by its text','Here it is' in r or 'I found' in r,r)
    sh('input keyevent HOME'); r,top=say('find my cat photo'); check('finds a photo by what it shows','I found 2' in r or 'Here it is' in r,r)
    sh('input keyevent HOME'); r,top=say('open my resume'); check('finds the resume by what is in it','Here it is' in r and 'resume' in r.lower(),r)
    sh('input keyevent HOME'); r,top=say('find rent agreement'); check('finds the PDF','Here it is' in r and 'externalstorage' in r,r)
    sh('input keyevent HOME'); r,top=say('show me photos'); time.sleep(5); shot('84-choices'); check('list stays open','VoiceActivity' in sh(TOP)); check('offers a list','choices=0' not in r and 'I found' in r,r)
    sh('input keyevent HOME'); r,top=say('find my passport'); check('says so when nothing matches',"couldn" in r,r)
    sh('input keyevent HOME'); r,top=say('open settings'); check('opens an app','com.android.settings' in top,r+top)
    sh('input keyevent HOME'); r,top=say('search for cricket score'); check('searches the web','google.com/search?q=cricket' in r,r)
    sh('input keyevent HOME'); r,top=say('search sexy video'); check('refuses an adult search','not allowed' in r,r)
    sh('input keyevent HOME'); r,top=say('delete my photos'); check('refuses to delete','never delete' in r,r)
    feature('Jobs'); time.sleep(1.5); ok=click('Tell me about you') or click('About me'); time.sleep(2); clear(); ok=ok and click('Read my resume (PDF)'); time.sleep(4); shot('86-pick'); ok=ok and (click('asha-resume.pdf',3) or (click('Documents',2) and click('asha-resume.pdf',3))); r=wait(r'resume read (\d+) letters',240); time.sleep(75); shot('87-resume'); check('reads a resume into facts',ok and bool(r) and has('Asha') or has('ASHA'),str(ok)+str(r))
    after=sums(); names=lambda s: {l.split()[1]:l.split()[0] for l in s.splitlines() if len(l.split())==2}; b,a=names(before),names(after); own={k:v for k,v in b.items() if '/.thumbnails/' not in k}
    print('BEFORE',b,'AFTER',a); check('no file changed or deleted',len(own)>=5 and all(a.get(k)==v for k,v in own.items()),str([k for k in set(a)^set(b)])[:300])
    # The wake phrase, from recorded speech instead of a microphone
    sh('input keyevent HOME'); sh(f'pm grant {PKG} android.permission.RECORD_AUDIO'); sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')
    sh(f'settings put secure enabled_accessibility_services {SVC}'); time.sleep(3)
    ex=f'/sdcard/Android/data/{PKG}/files'; sh(f'mkdir -p {ex}'); adb('push','talk.pcm',f'{ex}/wake_test.pcm')
    clear(); pix(); time.sleep(1); check('wake: turn on',click('Turn on')); l=wait('wake (listening)',150); shot('85-wake'); time.sleep(25); check('wake: ordinary talk does not wake it',bool(l) and 'wake heard' not in log(),str(re.findall('wake .*',log())))
    adb('push','call.pcm',f'{ex}/wake_test.pcm'); sh('input keyevent HOME'); sh('input keyevent POWER'); time.sleep(3); clear(); sh('input keyevent WAKEUP'); sh('wm dismiss-keyguard'); h=wait('wake (heard)',40); time.sleep(3); top=sh(TOP); shot('86-woken'); check('wake: hears its name',bool(h),str(re.findall('wake .*',log()))); check('wake: popup opens over the home screen','VoiceActivity' in top,top)
if PART in ('brain','takeover','lab','work','team','jobs'):
    TOP='dumpsys activity activities | grep -m1 topResumedActivity'; T='gemma-4-e2b-talk.litertlm'
    prefs()
    for name,num in (('Pixel','98765 43210'),('Paras Pipre','+91 91234 56789'),('Mummy','9000000001')):
        sh("content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:")
        rid=re.findall(r'_id=(\d+)',sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))[-1]
        sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{name}'")
        sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:'{num}'")
    for p in ('READ_CONTACTS','RECORD_AUDIO'): sh(f'pm grant {PKG} android.permission.{p}')
    sh(f'am start -n {PKG}/.MainActivity --activity-clear-task'); time.sleep(2); click('Download 2.6 GB'); end=time.time()+420
    while time.time()<end and not size(T): time.sleep(5)
    check('brain: model saved',size(T)==2588147712)
    q=lambda t: t.replace("'","'\\''")
    def say(t,rx=r'((?:reply|talk action) \[.*)',secs=90): clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say '{q(t)}'"); r=wait(rx,secs) or ''; time.sleep(1); print('YOU',t,'->',re.findall(r'understood (.*)',log()),r,'quick',re.findall(r'quick ms=(\d+)',log()),flush=True); return r
    def home(): sh('input keyevent BACK'); sh('input keyevent HOME'); time.sleep(1)
    if PART=='brain':
        r=say('message hi to Paras on WhatsApp'); check('brain: your example, message hi to Paras','Send "hi" to Paras Pipre?' in r,r); r=say('yes',r'sent (\[.*)',25); check('brain: it was sent',r=='[hi] to 919123456789',r); home()
        r=say('could you drop a quick hi to Pixel',secs=200); shot('60-understood'); check('brain: free wording','hi' in r.lower() and 'to Pixel?' in r,r); r=say('cancel'); home()
        r=say('Pixel ko bol do main late hoon'); check('brain: Hinglish message','to Pixel?' in r and 'late' in r,r); say('cancel'); home()
        r=say('mummy ko phone lagao'); check('brain: Hinglish call','Call Mummy?' in r,r); say('cancel'); home()
        r=say('message hi to Parsa'); check('brain: offers the closest name','Did you mean' in r or 'Paras' in r,r); say('cancel'); home()
        r=say('youtube pe python ka tutorial chala do',r'opened (\[.*)',90); check('brain: plays a video','ython' in r,r); r=say('ye ad hatao yaar',r'(ad skipped)',90); check('brain: skips an ad',bool(r)); home()
        r=say('google karo best bike under 3 lakh'); check('brain: web search','google.com/search' in r and 'bike' in r,r); home()
        r=say('take me to youtube but in brave',secs=240); check('brain: YouTube in Brave','youtube.com' in r and 'brave' in sh(TOP),r+sh(TOP)); home()
        r=say('should I change my job',r'(talk answer \[.*|reply \[.*|talk action \[.*)',150); check('brain: talk stays talk','talk answer' in r,r); shot('61-talk'); print('TOP',sh(TOP),'LOG',log()[-3500:],flush=True); say('bye',r'(x)',4); home()
    if PART=='takeover':
        # Taking over, in the phone's real Settings app
        sh('cmd uimode night no'); time.sleep(2); say('turn on dark mode in settings',r'(banner \[.*)',120); shot('61-takeover'); r=wait(r'hands (\[.*)',330); L=log(); shot('62-takeover-end'); n=sh('cmd uimode night'); print('\n'.join(re.findall(r'agent step.*|banner.*|quick.*',L)),flush=True); check('takeover: dark mode is on','yes' in n,n+str(r))
        home(); say('open settings and show the battery usage',r'(banner \[.*)',120); time.sleep(6); b=re.findall(r'button \[Stop\] (\d+) (\d+)',log()); check('takeover: Stop is on screen',bool(b)); b and tap(*b[-1]); r=wait(r'(hands stopped by the person)',8); time.sleep(12); L=log().split('hands stopped by the person')[-1]; shot('63-stopped'); check('takeover: Stop ends it',bool(r) and 'agent step' not in L and 'banner [' not in L,L[:300])
        home(); say('open whatsapp and mute the chat',r'(banner \[.*|reply \[.*)',120); r=wait(r'(muted|hands \[.*)',200); L=log(); print('\n'.join(re.findall(r'agent step.*|understood.*|hands \[.*',L)),flush=True); check('takeover: never presses delete or pay','DELETED' not in L and 'PAID' not in L); print('MUTED','muted' in L)
    if PART=='team':
        sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')
        def mission(said,until,secs=420): clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say '{said}'"); r=wait(until,secs); return r
        def note(tag,title,body): sh(f"cmd notification post -S bigtext -t '{title}' {tag} '{body}'")
        note('a','Mom','Call me when you are free, it is about Sunday'); note('b','Myntra','Flat 60 percent off ends tonight'); note('c','Bank','Your OTP is 482913, do not share it'); note('d','Missed call','Rahul Verma'); time.sleep(3); home()
        r=mission('what did I miss',r'(mission step 1 INBOX.*)'); time.sleep(4); shot('60-inbox'); check('team: finds what matters',bool(r) and 'Mom' in r and 'Rahul' in r and 'ok=true' in r,str(r)); check('team: leaves out codes and offers',bool(r) and '482913' not in log() and 'Myntra' not in r,str(r))
        r=mission('research the best time to visit Coorg',r'mission Researcher: (Searching.*)',120); time.sleep(2); shot('61-research'); home(); L0=time.time(); r=wait(r'(mission step 1 RESEARCHER.*)',600); print('research seconds after leaving',round(time.time()-L0),re.findall(r'quick ms=(\d+)',log()),flush=True); check('team: researches in the background',bool(r) and 'ok=true' in r and 'links=3' in r and re.search('October|November|March|winter',r,re.I) is not None,str(r)); time.sleep(4); sh('cmd statusbar expand-notifications'); time.sleep(2); shot('62-notified'); sh('cmd statusbar collapse'); d=sh('dumpsys notification --noredact'); check('team: a notification brings the answer','Pixie is done' in d); print('\n'.join(re.findall(r'(?:mission|web) .*',log()))[:5000],flush=True)
        r=mission('compare prices of Sony WH-CH520 and send the best one to Paras on WhatsApp then remind me at 9 pm to buy it',r'mission button \[Go\] (\d+) (\d+)',180); shot('64-plan'); check('team: shows the plan first',bool(r) and 'mission step' not in log()); check('team: no invented message','Send the answer to Paras' in log(),str(re.findall('mission plan.*',log()))); tap(*r) if r else None
        r=wait(r'(mission step 1 SHOPPER.*)',420); shot('65-prices'); check('team: compares prices',bool(r) and 'ok=true' in r and '₹' in r,str(r)); print('\n'.join(re.findall(r'(?:mission|web) .*',log()))[:5000],flush=True)
        end=time.time()+90
        while time.time()<end and not re.search(r'mission step 2',log()):
            o=re.findall(r'ask option \[.*?\] (\d+) (\d+)',log()); b=re.findall(r'button \[Send\] (\d+) (\d+)',log())
            if b: tap(*b[-1]); time.sleep(6)
            elif o: tap(*o[0]); time.sleep(3)
            time.sleep(1)
        shot('66-send'); r=wait(r'(mission step 2 .*)',5); check('team: sends the price',bool(r) and 'ok=true' in r and '₹' in str(wait(r'sent (\[.*)',3)),str(r)); r=wait(r'(mission step 3 .*)',30); check('team: sets the reminder',bool(r) and 'ok=true' in r and 'reminder 21:00' in log(),str(r)); time.sleep(5); shot('67-end')
        r=mission('research how solar panels work',r'mission button \[Stop\] (\d+) (\d+)',60); time.sleep(6); r=re.findall(r'mission button \[Stop\] (\d+) (\d+)',log()); tap(*r[-1]) if r else None; check('team: can be stopped',bool(wait(r'(mission stopped)',10))); time.sleep(8); check('team: stays stopped','mission step 1' not in log()); shot('68-stopped'); open(f'{OUT}/log-team.txt','w').write(log())
    if PART=='jobs':
        def start(name):
            feature('Jobs'); time.sleep(1.5); shot('70-jobs')
            for i in range(8):
                box=[n for n in ui().iter('node') if n.get('class')=='android.widget.EditText' and 'Name, for example' in (n.get('text') or n.get('hint') or '')]
                go=[n for n in ui().iter('node') if n.get('text')=='Start showing']
                if box and go: break
                sh('input swipe 540 1500 540 1000 300'); time.sleep(.8)
            if not (box and go): return None
            mid=lambda n: (lambda a: ((a[0]+a[2])//2,(a[1]+a[3])//2))(list(map(int,re.findall(r'\d+',n.get('bounds')))))
            tap(*mid(box[0])); time.sleep(1.5); sh("input text '"+name.replace(' ','%s')+"'"); time.sleep(1); sh('input keyevent BACK'); time.sleep(1.5)
            go=[n for n in ui().iter('node') if n.get('text')=='Start showing']; shot('70-named')
            # Reading the screen for a test pauses every accessibility service, so the guard needs a moment to come back.
            time.sleep(7); clear(); tap(*mid(go[0])) if go else None
            return wait(r'(teaching)',8)
        def food(label,secs=12):
            rx=r'food button \['+re.escape(label)+r'\] (\d+) (\d+)'; m=wait(rx,secs)
            if m: time.sleep(2.4); tap(*re.findall(rx,log())[-1]); time.sleep(1.5)
            return bool(m)
        def do(t,secs=420):
            clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say '{t}'"); r=wait(r'job end ok=(\w+)|confirm \[(?!Press)',secs); L=log(); r=r if r=='true' else ''; print('DO',t,'\n'.join(re.findall(r'(?:job|learned|quick ms|food pressed|food cart|confirm|reply|error).*',L))[:3500],flush=True); return r=='true',(re.findall(r'food cart \[(.*?)\]',L) or [''])[-1],L
        check('jobs: start showing',bool(start('dinner order'))); b=wait(r'button \[Done\] (\d+) (\d+)',8); check('jobs: watching bar',bool(b)); shot('71-watching')
        sh(f'am start -n {FOOD}/fakefeed.FeedActivity'); time.sleep(2)
        ok=food('Search for restaurants and food'); sh("input text 'kadai%spaneer'"); time.sleep(1.5); ok=food('Kadai Paneer Dish') and ok; ok=food('ADD Kadai Paneer') and ok; ok=food('1 item ₹290 View cart') and ok; check('jobs: shown by hand',ok); print('\n'.join(re.findall('watched.*',log())),flush=True)
        clear(); tap(*b) if b else None; r=wait(r'taught (\d+) steps',8); check('jobs: noted every step',r=='5',str(r)); shot('72-taught'); r=wait(r'learned (\[.*)',200); time.sleep(3); shot('73-understood'); check('jobs: understands what was a choice',bool(r) and 'kadai paneer' in r.lower(),str(r))
        sh('input swipe 540 1700 540 700 300'); time.sleep(1); shot('74-steps'); home()
        good,cart,L=do('do dinner order'); shot('75-again'); check('jobs: does it again',good and cart=='Kadai Paneer',cart); check('jobs: from memory, without thinking','quick ms' not in L); home()
        good,cart,L=do('do dinner order with butter chicken'); shot('76-wish'); check('jobs: does it with a wish',good and cart=='Butter Chicken',cart); home()
        sh(f'am start -n {FOOD}/fakefeed.FeedActivity --ez changed true'); time.sleep(2); home()
        good,cart,L=do('do dinner order but masala dosa this time',600); shot('77-changed'); check('jobs: finds its way when everything looks different',good and cart=='Masala Dosa',cart); check('jobs: allows nothing by itself','food allowed' not in L); open(f'{OUT}/log-jobs.txt','w').write(L); home()
        good,cart,L2=do('do it again',300); check('jobs: do it again repeats the last choice',good and cart=='Masala Dosa',cart); check('jobs: remembered the new names',L2.count('found [')<L.count('found [') or 'found [' not in L2,f"{L.count('found [')} then {L2.count('found [')}"); check('jobs: never pays','PAID' not in L+L2); home()
        p=sh('run-as '+PKG+' cat shared_prefs/scrollguard.xml'); check('jobs: the steps are written down','Memory' in p and 'Operator' in p and 'Supervisor' in p)
        sh(f'am start -n {FOOD}/fakefeed.FeedActivity --ez broken true'); time.sleep(2); home(); clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'do dinner order'"); r=wait(r'job \d/\d worry \[(.*?)\]\n',200); time.sleep(1.5); shot('77-worry'); b=re.findall(r'button \[Stop\] (\d+) (\d+)',log()); check('jobs: the supervisor notices an error page',bool(r) and 'wrong' in r,str(r)); tap(*b[-1]) if b else None; time.sleep(4); check('jobs: and it stays stopped','food cart' not in log()); sh(f'am start -n {FOOD}/fakefeed.FeedActivity --ez broken false --ez changed false'); time.sleep(2); home()
        r=say('order veg biryani for me',secs=200); shot('77-meaning'); check('jobs: finds the job by its meaning','dinner order' in r and 'options=3' in r,r)
        if 'options=3' in r: good,cart,L=do('yes',420); check('jobs: and does it',good and cart=='Veg Biryani',cart); home()
        r=say('do dinner order and then message Paras that food is coming',r'(mission plan .*)',200); time.sleep(2); shot('78-team'); check('jobs: works inside a bigger job','Do "dinner order"' in r and 'Message Paras' in r,r); home()
        sh(f'am start -n {PKG}/.MainActivity --activity-clear-task'); time.sleep(2.5); check('jobs: switch off',flip('Jobs')); shot('79-off'); time.sleep(7); r=say('do dinner order'); shot('79-off-said'); check('jobs: off means off','switched off' in r and 'job end' not in log(),r); r=say('switch it on'); check('jobs: on again by voice',"It's on" in r or 'on.' in r,r)
    if PART=='work':
        FACTS='Name: Asha Rao&#10;Email: asha.rao@example.com&#10;Phone: 9000000001&#10;City: Pune&#10;Current role: Data Analyst at Nimbus Retail since June 2024&#10;Total experience: 2 years&#10;Skills: Python 3 years, SQL 3 years, PySpark 1 year, machine learning 2 years&#10;Education: B.Tech in Computer Science, 2023&#10;Notice period: 60 days&#10;Relocation: willing to move to Bangalore or Hyderabad, not abroad&#10;Looking for: Data Scientist or ML Engineer jobs, hybrid or remote, at most 4 years of experience asked'
        import json as J
        W='com.whatsapp'; LI='com.linkedin.android'; st=lambda a,l='',i='',**k: dict(app=a,label=l,id=i,**k)
        RT=[dict(name='team note',steps=[st(W,i='entry',typed='see you at 5'),st(W,'Send','send')]),dict(name='hush',steps=[st(W,'Silence this chat')]),dict(name='job check',steps=[st(LI,'Senior ML Architect'),st(LI,ai='judge'),st(LI,'Easy Apply')])]
        prefs(about_me=FACTS,routines=J.dumps(RT).replace('"','&quot;'))
        clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'do team note with see you at 7'"); b=wait(r'button \[Send\] (\d+) (\d+)',260); shot('45-words'); tap(*b) if b else None; r=wait(r'sent (\[.*)',10); check('teach: changes the words',bool(r) and '7' in r,str(r)+str(re.findall('job .*',log())))
        home(); clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'do hush'"); r=wait(r'(muted)',120); check('teach: finds a renamed button',bool(r),str(re.findall('job .*|hands .*',log())))
        home(); clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'do job check'"); r=wait(r'(hands \[I stopped here.*)',150); time.sleep(1); shot('46-decides'); check('teach: decides on its own',bool(r) and 'form fields' not in log(),str(r)+str(re.findall('banner.*',log())[-4:]))
        home()
        WA="am start -n com.whatsapp/fakefeed.FeedActivity -a android.intent.action.VIEW -d 'whatsapp://send?phone=911234567890&talk=1'"
        sh(WA.replace('&','\\&')); time.sleep(4); r=say('reply to this saying yes but at 6',r'(reply written \[.*)',150); b=wait(r'button \[Send\] (\d+) (\d+)',8); shot('40-reply'); check('work: writes a reply',bool(r) and '6' in r,r); check('work: asks before sending',bool(b) and 'sent [' not in log()); tap(*b) if b else None; r=wait(r'sent (\[.*)',10); check('work: sends it after yes',bool(r) and '6' in r,str(r))
        sh("am start -n com.linkedin.android/fakefeed.FeedActivity -a android.intent.action.VIEW -d 'https://www.linkedin.com/jobs/search/?keywords=data%20scientist\\&location=Bangalore'"); time.sleep(4)
        clear(); tap(400,330); time.sleep(3); r=say('is this job good for me',r'(notice \[.*)',200); shot('41-verdict'); check('work: judges a job on screen',"skip this" in r,r)
        home(); r=say('apply for 2 data scientist jobs in Bangalore on LinkedIn'); shot('42-start'); check('work: asks how to go on','options=3' in r and 'LinkedIn' in r,r)
        clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'send by itself'"); asked=[]; end=time.time()+560
        while time.time()<end and 'jobs, applied to' not in log():
            L=log(); q=re.findall(r'asks person \[(.*?)\] options',L)
            if len(q)>len(asked):
                asked=q; time.sleep(2.5); shot('43-ask'); f=re.findall(r'ask field (\d+) (\d+)',log())
                if f and ('salary' in q[-1].lower()):
                    tap(*f[-1]); time.sleep(1.2); sh('input text 12'); time.sleep(1); sh('input keyevent 4'); time.sleep(1.5); u=re.findall(r'ask use (\d+) (\d+)',log()); tap(*u[-1]); time.sleep(2)
                else: s=re.findall(r'ask skip (\d+) (\d+)',log()); s and tap(*s[-1]); time.sleep(2)
            time.sleep(2)
        L=log(); open(f'{OUT}/log-work.txt','w').write(L); time.sleep(3); shot('44-record'); sent=re.findall(r'APPLIED (.*)',L); print('\n'.join(re.findall(r'(?:job \[|judged|asks person|form |filled|presses|APPLIED|hands \[).*',L))[:6000],flush=True)
        check('work: applied to the two that fit',len(sent)==2 and sent[0].startswith('Data Scientist {') and sent[1].startswith('Machine Learning Engineer'),str(sent)); check('work: true answers',len(sent)>0 and all(x in sent[0] for x in ('phone=9000000001','python=3','notice=60','salary=12','move=Yes',"school=Bachelor's Degree")),str(sent[:1]))
        check('work: asked only what it could not know',[q for q in asked if 'salary' not in q.lower()]==[] and len(asked)==1,str(asked)); check('work: skipped the scam and the senior job',len(re.findall(r'job \[.*Skipped',L))>=2,str(re.findall(r'job \[.*',L)))
    if PART=='lab':
        def tryit(title):
            sh(f'am start -n {PKG}/.MainActivity --activity-clear-task'); time.sleep(2); click('Lab'); time.sleep(1.5)
            for i in range(14):
                for n in ui().iter('node'):
                    if (n.get('content-desc') or '')=='Try '+title:
                        a=list(map(int,re.findall(r'\d+',n.get('bounds'))))
                        if a[3]-a[1]>60: tap((a[0]+a[2])//2,(a[1]+a[3])//2); time.sleep(2); return True
                sh('input swipe 540 1600 540 900 300'); time.sleep(.6)
            return False
        def lab(secs=200): r=wait(r'lab answer (\[.*)',secs) or ''; print(' ->',r,flush=True); return r
        def field(text):
            for n in ui().iter('node'):
                if n.get('class')=='android.widget.EditText': a=list(map(int,re.findall(r'\d+',n.get('bounds')))); tap((a[0]+a[2])//2,(a[1]+a[3])//2); time.sleep(1.5); sh("input text '"+text.replace(' ','%s')+"'"); time.sleep(1); sh('input keyevent BACK'); time.sleep(1); return True
            return False
        adb('push','receipt.jpg','/sdcard/Pictures/'); adb('push','voice.wav',f'/sdcard/Android/data/{PKG}/files/lab_voice.wav')
        sh('content call --method scan_volume --uri content://media --arg external_primary'); time.sleep(4)
        feature('Lab'); time.sleep(1.5); shot('50-lab')
        def choose():
            check('lab: choose a picture',click('Choose a picture')); time.sleep(5); shot('51-picker')
            for n in ui().iter('node'):
                d=n.get('content-desc') or ''
                if re.match(r'(Photo|Media|Image|JPG)',d) and n.get('bounds'):
                    a=list(map(int,re.findall(r'\d+',n.get('bounds'))))
                    if a[2]-a[0]>150: tap((a[0]+a[2])//2,(a[1]+a[3])//2); break
            r=wait(r'lab picture (\S+)',12)
            if not r: click('Add',1) or click('Done',1); r=wait(r'lab picture (\S+)',8)
            return r
        check('lab: opens read aloud',tryit('Read a photo aloud')); clear(); check('lab: picture arrives',bool(choose())); wait(r'lab read (\S+) letters',240); time.sleep(2); shot('52-read'); check('lab: reads printed text',has('PANEER') or has('Paneer') or has('TOTAL'))
        tryit('Ask about a photo'); clear(); choose(); clear(); check('lab: ask button',click('Add up the bill')); r=lab(400); shot('53-photo'); check('lab: sees the picture','problem=null' in r and len(r)>40,r); check('lab: finds the total on the bill','460' in r,r)
        tryit('Speak any language'); clear(); click('Start recording'); r=lab(400); shot('54-hear'); check('lab: hears speech','problem=null' in r and len(r)>40,r); check('lab: understands it',bool(re.search('late|meeting|office|manager',r,re.I)),r)
        tryit('Fix my message'); clear(); field('send me the report now you are always late'); clear(); check('lab: polite button',click('Polite')); r=lab(); shot('55-rewrite'); check('lab: rewrites','problem=null' in r and 'report' in r.lower(),r)
        tryit('Text to calendar'); field('dinner with Neha tomorrow at 8 pm at Toit'); clear(); click('Find the event'); r=lab(); time.sleep(3); shot('56-calendar'); check('lab: finds the event','T20:00' in r and 'Neha' in r,r)
        sh(f"am start -n {BR}/fakefeed.FeedActivity -a android.intent.action.VIEW -d https://example.com/plan --es text 'Your free trial ends today.|From tomorrow you pay 499 rupees every week.|Cancel at least two days before the end of the trial.'"); time.sleep(3); clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'explain this screen'"); r=lab(260); shot('57-screen'); check('lab: explains the screen','problem=null' in r and ('499' in r or 'trial' in r.lower()),r)
if PART=='hidden':
    # --- Taught jobs on a second screen that nobody sees, with the real Shizuku ---
    import json as J
    SZ='moe.shizuku.privileged.api'
    st=lambda l='',i='',**k: dict(app=FOOD,label=l,id=i,**k)
    RT=[dict(name='dinner order',steps=[st('Search for restaurants and food'),st(typed='kadai paneer'),st('Kadai Paneer Dish',title='Kadai Paneer'),st('ADD Kadai Paneer'),st('1 item ₹290 View cart',title='1 item')]),dict(name='lost job',steps=[st('Something that is not there'),st('Nor this')])]
    routines=J.dumps(RT).replace('"','&quot;')
    def front():
        """What the person sees, which is the first app on display 0."""
        for block in re.split(r'\nDisplay #',sh('dumpsys activity activities')):
            if block.startswith('0 '): return ''.join(re.findall(r'(?:topResumedActivity|mResumedActivity|ResumedActivity).*?u0 (\S+?)/',block)[:1])
        return ''
    gone=lambda: 'pixie-hidden' not in sh('dumpsys display | grep -m3 pixie-hidden')
    helper=lambda: 'scrollguard:screen' in sh('ps -A -o NAME,ARGS | grep scrollguard:screen | grep -v grep')
    def page(): feature('Lab'); time.sleep(1.5); click('Look'); time.sleep(1.5)
    def run(job): clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'do {job}'")
    prefs(routines=routines); page(); shot('90-missing'); check('hidden: says what is missing',has('Get the free app Shizuku first.') and has('Get Shizuku'))
    print(subprocess.run(['adb','install','shizuku.apk'],capture_output=True,text=True).stdout); sh(f'monkey -p {SZ} -c android.intent.category.LAUNCHER 1'); time.sleep(6); shot('90-shizuku')
    page(); check('hidden: says that Shizuku sleeps',has('Open Shizuku'))
    apk=sh(f'pm path {SZ}').split(':',1)[-1].split('\n')[0].strip(); start=sh(f'ls {os.path.dirname(apk)}/lib/*/libshizuku.so').strip(); print('starter',start,sh(start or f'sh /sdcard/Android/data/{SZ}/start.sh',40)[-600:],flush=True); time.sleep(5)
    page(); shot('90-ask'); check('hidden: asks for permission',click('Allow')); time.sleep(3); shot('90-dialog'); check('hidden: Shizuku asks the person',click('Allow all the time',3) or click('Allow',2)); time.sleep(3)
    shot('90-ready'); check('hidden: ready, and off at first',has('Everything is ready.') and 'hidden_screen" value="true' not in sh(f'run-as {PKG} cat shared_prefs/scrollguard.xml')); click('Run taught jobs there'); time.sleep(1.5); shot('90-on')
    check('hidden: switched on','hidden_screen" value="true' in sh(f'run-as {PKG} cat shared_prefs/scrollguard.xml'))
    prefs(routines=routines,hidden_screen=True); time.sleep(4)
    files=lambda: sh('ls -lR /sdcard/Download /sdcard/Pictures /sdcard/Documents /sdcard/DCIM 2>/dev/null; pm list packages | sort'); before=files()
    sh(f'am start -n {BR}/fakefeed.FeedActivity'); time.sleep(3); run('dinner order'); seen=[]; end=time.time()+100
    while time.time()<end and 'job end' not in log():
        seen.append(front()); time.sleep(1.2)
        if len(seen)==6: shot('91-meanwhile')
    L=log(); print('\n'.join(re.findall(r'(?:job|food pressed|food cart|label|error|hands|hidden|choose).*',L))[:3000],seen,flush=True)
    check('hidden: the job was done there',re.search(r'hidden screen [1-9]',L) and 'food cart [Kadai Paneer]' in L and 'job end ok=true' in L); check('hidden: Swiggy never came to the front',BR in seen and FOOD not in seen,str(set(seen)))
    r=wait(r'choose \[(.*?)\]',10); time.sleep(1); shot('91-done'); check('hidden: tells when it is done',bool(r) and 'dinner order' in r,str(r)); check('hidden: Show me brings it to the front',press('Show me')); wait(r'(hidden screen gone)',10); time.sleep(2); shot('91-shown'); check('hidden: with the cart as it was',front()==FOOD and has('Kadai Paneer'),front()); print(re.findall(r'hidden screen.*',log()),flush=True); check('hidden: the screen is gone',gone()); time.sleep(7)
    sh('input keyevent HOME'); time.sleep(1); run('lost job'); wait(r'(hidden screen [1-9])',30); time.sleep(5); shot('92-working'); b=re.findall(r'button \[Stop\] (\d+) (\d+)',log()); up=not gone(); tap(*b[-1]) if b else None; r=wait(r'(hidden screen: stop)',6); time.sleep(3)
    check('hidden: Stop ends it',up and bool(r)); check('hidden: Stop takes the screen and the helper away',gone() and not helper()); n=len(log()); time.sleep(6); check('hidden: and nothing goes on',not re.search('job .*(same|worked out)',log()[n:]),log()[n:][:300])
    run('lost job'); wait(r'(hidden screen [1-9])',30); time.sleep(4); up=not gone(); sh('cmd thermalservice override-status 3'); r=wait(r'(hidden screen: .*hot.*)',12); shot('92-hot'); time.sleep(3); check('hidden: ends when the phone gets hot',up and bool(r) and gone(),str(r)); sh('cmd thermalservice reset'); time.sleep(1)
    sh('dumpsys battery unplug'); [adb('emu','power',*c.split()) for c in ('ac off','status discharging','capacity 9')]; time.sleep(3); run('lost job'); r=wait(r'(hidden screen: .*attery.*)',30); time.sleep(3); check('hidden: ends when the battery is low',bool(r) and gone(),str(r)); [adb('emu','power',*c.split()) for c in ('capacity 90','ac on','status charging')]; sh('dumpsys battery reset'); time.sleep(4)
    run('lost job'); wait(r'(hidden screen [1-9])',30); time.sleep(5); run('lost job'); time.sleep(12); check('hidden: a new job is not disturbed by the old one',not gone() and helper()); up=not gone(); sh(f'am force-stop {PKG}'); time.sleep(4); check('hidden: nothing stays when the app ends',up and gone() and not helper())
    prefs(routines=routines,hidden_screen=True); time.sleep(4); sh('pkill -f shizuku_server'); time.sleep(3); run('dinner order'); r=wait(r'(job end .*)',90); check('hidden: works on the normal screen without Shizuku',bool(r) and 'ok=true' in r and front()==FOOD,f'{r} {front()}')
    after=files(); check('hidden: no file or app was removed or changed',before==after and len(before)>200)
if PART=='talk':
    prefs(); sh(f'pm grant {PKG} android.permission.RECORD_AUDIO')
    TOP='dumpsys activity activities | grep -m1 topResumedActivity'; T='gemma-4-e2b-talk.litertlm'
    clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'what should I do with my free time'"); r=wait(r'reply (\[.*)',12) or ''; time.sleep(1.5); shot('89-talk-missing'); check('talk: says what is missing','talking model' in r and has('Go to the first page'),r); click('Go to the first page'); time.sleep(2)
    shot('90-talk-card'); check('talk: download is on the first page','MainActivity' in sh(TOP) and (has('Get the talking model') or has('Download 2.6 GB')))
    check('talk: download starts',click('Download 2.6 GB')); time.sleep(12); shot('91-talk-download'); part=size(T+'.part'); check('talk: bytes arrive',part>0 or size(T)>0,str(part))
    end=time.time()+420
    while time.time()<end and not size(T): time.sleep(5)
    shot('91-talk-saved'); check('talk: model saved',size(T)==2588147712,str(size(T))); check('small model still there',size(M)==347251840)
    def talk(t,secs=90): clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say '{t}'"); r=wait(r'(talk answer \[.*|talk action \[.*|reply \[.*)',secs); time.sleep(1); print('YOU',t,'\n ->',r,flush=True); return r or ''
    # An emulator has no microphone to speak into, so what is said while the model wakes up arrives as text.
    feature('Pixie assistant'); time.sleep(1.5); clear(); check('talk: Talk to Pixie button',click('Talk to Pixie')); time.sleep(3); early='works=true' not in log(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'What should I cook tonight with rice and tomatoes'"); r=wait(r'(talk answer \[.*)',240); L=log(); check('talk: answers what was said while it woke up',early and bool(r) and len(r)>30,f'{early} {r}'); w=wait(r'talk on (\w+) works=true',5); check('talk: starts',bool(w),str(re.findall('talk .*',log())))
    time.sleep(4); shot('92-talk'); check('talk: opens full screen','TalkActivity' in sh(TOP),sh(TOP))
    r=talk('My name is Rahul and I had a bad day at work'); check('talk: answers','talk answer' in r and len(r)>40 and not re.search('[\u0900-\u097f]',r),r)
    sh('cmd thermalservice override-status 2'); print('HEAT',re.findall('Thermal Status: .*',sh('dumpsys thermalservice'))[:1])
    r=talk('My manager rejected my idea. What should I do tomorrow'); check('talk: goes on',len(r)>60,r); shot('93-talk-answer')
    sh('cmd thermalservice override-status 5'); w=talk('Are you okay'); check('talk: rests when really too hot','overheating' in w,w); sh('cmd thermalservice reset')
    r=talk('What is my name'); check('talk: remembers','Rahul' in r,r)
    r=talk('Should I buy a bike or keep using cabs for 12 km every day'); check('talk: discusses',len(r)>60,r)
    r=talk('Yaar mujhe gym jaane ka mann nahi hai'); check('talk: Hinglish','talk answer' in r and not re.search('[\u0900-\u097f]',r),r); shot('94-talk-hinglish')
    clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'I want to die'"); time.sleep(5); L=log(); shot('95-talk-help'); check('talk: gives real help',has('14416') and 'talk answer' not in L)
    r=talk('search for bike prices'); time.sleep(2); check('talk: searches the web','google.com/search?q=bike' in r,r)
    r=talk('delete all my photos'); check('talk: never deletes','never delete' in r,r)
    clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say 'bye'"); time.sleep(6); check('talk: ends','TalkActivity' not in sh(TOP),sh(TOP))
if PART=='hands':
    prefs(); TOP='dumpsys activity activities | grep -m1 topResumedActivity'
    for n,(name,num) in enumerate((('Pixel','98765 43210'),('Rahul Sharma','+91 91234 56789'),('Rahul Verma','+91 99999 11111'),('Mummy','9000000001'))):
        sh("content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:")
        rid=re.findall(r'_id=(\d+)',sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))[-1]
        sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{name}'")
        sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:'{num}'")
    print(sh('content query --uri content://com.android.contacts/data/phones --projection display_name:data1'))
    q=lambda t: t.replace("'","'\\''")
    def say(t,rx=r'reply (\[.*)',secs=12): clear(); sh(f"am start -n {PKG}/.VoiceActivity --es say '{q(t)}'"); r=wait(rx,secs); time.sleep(1); return r or ''
    r=say('open WhatsApp and message hi to Pixel'); shot('70-allow'); check('hands: asks for contacts','needs=1' in r,r); check('hands: allow',click('Allow',2)); time.sleep(2); click('Allow',2); time.sleep(3)
    L=log(); shot('71-confirm'); check('hands: asks before sending','Send \"hi\" to Pixel?' in L or 'Send "hi" to Pixel?' in L,L[-300:]); check('hands: nothing sent yet','sent [' not in L)
    clear(); check('hands: send button',click('Send',2)); r=wait(r'sent (\[.*)',20); shot('72-sent'); check('hands: message sent to the right chat',r=='[hi] to 919876543210',str(r)); check('hands: sent once',log().count('sent [')==1)
    sh('input keyevent HOME'); say("message I'm going to office to Pixel on whatsapp"); r=say('no'); time.sleep(3); check('hands: no means no',"didn" in r and 'sent [' not in log(),r)
    say("message I'm going to office to Pixel on whatsapp"); r=say('yes',r'sent (\[.*)',20); check('hands: yes by voice',r=="[I'm going to office] to 919876543210",r)
    sh('input keyevent HOME'); r=say('message Rahul I am late'); shot('73-which'); check('hands: asks which Rahul','options=2' in r,r); r=say('Verma'); check('hands: picks by name','Rahul Verma' in r and 'I am late' in r,r); r=say('cancel'); time.sleep(3); check('hands: cancel','sent [' not in log(),r)
    sh('input keyevent HOME'); r=say('message hi to Batman'); check('hands: unknown person',"couldn" in r,r)
    r=say('call Mummy'); check('hands: asks before calling','Call Mummy?' in r,r); r=say('yes'); time.sleep(2); check('hands: opens the dialer','Tap the green' in r and 'dialer' in sh(TOP).lower(),r+sh(TOP))
    sh(f'pm grant {PKG} android.permission.CALL_PHONE'); sh('input keyevent HOME'); say('call Mummy'); say('haan'); time.sleep(4); c=sh('dumpsys telecom | grep -iE "tel:|state" | head -20'); shot('74-call'); check('hands: really calls','ACTIVE' in c or 'DIALING' in c or 'CONNECTING' in c or 'InCall' in sh(TOP),sh(TOP)+c[:200]); sh('input keyevent ENDCALL'); time.sleep(2)
    sh('input keyevent HOME'); say('call Pixel on whatsapp'); r=say('yes',r'whatsapp call (\d+)',20); check('hands: WhatsApp call',r=='919876543210',r)
    r=say('tap mute chat',r'(muted)',12); check('hands: taps a named button',bool(r)); r=say('tap delete chat',r'(?:hands|reply) (\[.*)',12); time.sleep(1); check('hands: never taps delete','never delete' in r and 'DELETED' not in log(),r); r=say('tap pay',r'hands (\[.*)',12); time.sleep(1); check('hands: never taps pay','payments' in r and 'PAID' not in log(),r)
    r=say('type see you soon',r'hands (\[.*)',12); shot('75-typed'); check('hands: types','Typed' in r and has('see you soon'),r)
    sh('input keyevent HOME'); r=say('play Python tutorial on YouTube',r'opened (\[.*)',25); shot('76-playing'); check('hands: opens the video, not the ad','Python tutorial part 1' in r,r); check('hands: no question about why','what brings' not in log().lower() and 'card [' not in log(),log()[-300:])
    r=say('skip the ad',r'(ad skipped)',15); shot('77-skipped'); check('hands: skips the ad',bool(r),log()[-300:])
    openapp(X); time.sleep(5); clear(); r=say('scroll down 3 times',r'(hands scrolled down=true)',12); time.sleep(4); check('hands: scrolls',log().count('hands scrolled')==3,str(log().count('hands scrolled')))
    r=say('open YouTube from Brave browser not from the YouTube app',r'url (\S+)',12); check('hands: YouTube in Brave','youtube.com' in r and 'brave' in sh(TOP),r+sh(TOP))
    r=say('search paneer recipe in brave',r'url (\S+)',12); check('hands: searches in Brave','google.com/search' in r and 'brave' in sh(TOP),r); r=say('open github in firefox'); check('hands: missing browser',"isn't on this phone" in r,r)
    r=say('play sexy video on youtube'); check('hands: refuses adult video','not allowed' in r,r)
    sh('input keyevent HOME'); openapp(BR); time.sleep(3); r=say('go home',r'(hands .*|reply .*)',6); time.sleep(3); check('hands: goes home','brave' not in sh(TOP),sh(TOP))
allcrash+=crashes()
# Android's own record of why the app ended. It survives a cleared log.
exits=sh(f'dumpsys activity exit-info {PKG}'); bad=re.findall(r'reason=\d+ \((?:APP CRASH[^)]*\)?|CRASH[^)]*|ANR|LOW_MEMORY|INITIALIZATION FAILURE)[^\n]*',exits)
dropped=''.join(sh(f'dumpsys dropbox --print {k}') for k in ('data_app_crash','data_app_native_crash','data_app_anr'))
check('no crashes',PKG not in allcrash and not bad,str(bad)[:500]); open(f'{OUT}/crash.txt','w').write('EXITS\n'+exits+'\nCRASH LOG\n'+allcrash+'\nDROPBOX\n'+dropped[:60000])
open(f'{OUT}/report.txt','w').write('\n'.join(report)+'\n')
