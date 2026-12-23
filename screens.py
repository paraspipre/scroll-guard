"""Twenty simple drawn phone screens with known targets. 540x1200, like a scaled phone screenshot."""
from PIL import Image,ImageDraw,ImageFont
import glob
def font(s,b=False):
    for p in (['/usr/share/fonts/truetype/roboto/unhinted/RobotoTTF/Roboto-%s.ttf'%('Medium' if b else 'Regular')]+glob.glob('/usr/share/fonts/**/Roboto-%s.ttf'%('Medium' if b else 'Regular'),recursive=True)+['/usr/share/fonts/truetype/dejavu/DejaVuSans%s.ttf'%('-Bold' if b else '')]):
        try: return ImageFont.truetype(p,s)
        except OSError: pass
    raise SystemExit('no font')
W,H=540,1200
class S:
    def __init__(s,app,bg='white'):
        s.app=app; s.im=Image.new('RGB',(W,H),bg); s.d=ImageDraw.Draw(s.im); s.items=[]; s.d.text((22,12),'9:41',font=font(20,True),fill='black'); s.d.rectangle((478,16,512,32),outline='black',width=2); s.d.rectangle((481,19,500,29),fill='black')
        s.d.rounded_rectangle((190,1184,350,1190),3,fill='#555')
    def add(s,label,box,kind='tap',state=''): s.items.append((label,box,kind,state))
    def t(s,x,y,txt,size=24,b=False,c='#1b1b1f'): s.d.text((x,y),txt,font=font(size,b),fill=c)
    def back(s): s.d.line([(44,66),(28,82),(44,98)],fill='#222',width=4); s.d.line([(28,82),(58,82)],fill='#222',width=4); s.add('Back',(10,54,74,110))
    def search(s,x,y): s.d.ellipse((x,y,x+24,y+24),outline='#222',width=4); s.d.line([(x+21,y+21),(x+34,y+34)],fill='#222',width=5)
    def dots(s,x,y): [s.d.ellipse((x,y+i*12,x+6,y+i*12+6),fill='#222') for i in range(3)]
    def switch(s,y,on): 
        s.d.rounded_rectangle((440,y,506,y+36),18,fill='#3b5bdb' if on else '#d5d5dc',outline='#777'); x=472 if on else 446; s.d.ellipse((x,y+4,x+28,y+32),fill='white')
def rows(s,y,data,h=92):
    for name,sub,state in data:
        s.t(90,y+16,name,24); s.d.ellipse((26,y+22,66,y+62),fill='#dfe3f6')
        if sub: s.t(90,y+50,sub,18,c='#5c5f68')
        if state: s.switch(y+26,state=='on')
        s.add((name+' '+sub).strip(),(0,y,W,y+h),'switch' if state else 'tap',state); y+=h
def settings():
    s=S('Settings'); s.t(28,60,'Settings',38,True); s.d.rounded_rectangle((20,122,520,178),28,fill='#eceef6'); s.search(44,136); s.t(96,136,'Search settings',22,c='#5c5f68'); s.add('Search settings',(20,122,520,178))
    rows(s,196,[('Network & internet','Mobile, Wi-Fi, hotspot',''),('Connected devices','Bluetooth, pairing',''),('Apps','Assistant, recent apps, default apps',''),('Notifications','Notification history, conversations',''),('Battery','82%',''),('Storage','54% used - 58 GB free',''),('Sound & vibration','Volume, haptics, Do Not Disturb',''),('Display','Dark theme, font size, brightness',''),('Wallpaper & style','Colors, themed icons, app grid',''),('Accessibility','Display, interaction, audio','')]); return s
def display(dark):
    s=S('Settings'); s.back(); s.t(28,120,'Display',38,True); rows(s,196,[('Brightness level','63%',''),('Lock screen','Show all notification content',''),('Screen timeout','After 1 minute of inactivity',''),('Dark theme','On' if dark else 'Will never turn on automatically','on' if dark else 'off'),('Font size','Default',''),('Auto-rotate screen','','on')]); return s
def network():
    s=S('Settings'); s.back(); s.t(28,120,'Network & internet',38,True); rows(s,196,[('Internet','Home_5G',''),('Calls & SMS','Jio',''),('SIMs','Jio',''),('Airplane mode','','off'),('Hotspot & tethering','Off',''),('Data Saver','Off',''),('VPN','None','')]); return s
def chats():
    s=S('Chatter'); s.t(24,60,'Chatter',34,True,'#0a7a55'); s.d.rectangle((372,70,406,94),outline='#222',width=4); s.d.ellipse((382,75,396,89),outline='#222',width=3); s.add('Camera',(360,54,418,110)); s.search(432,68); s.add('Search',(420,54,478,110)); s.dots(500,66); s.add('More options',(480,54,536,110))
    y=130
    for n,m,tm in [('Rahul','See you tomorrow','9:12'),('Family','Papa: dinner is ready','8:55'),('Office team','Neha: call at 4','8:20'),('Neha','Thanks!','Yesterday'),('Cricket','Amit: who is coming?','Yesterday')]:
        s.d.ellipse((22,y+16,82,y+76),fill='#c9d8d2'); s.t(100,y+18,n,25,True); s.t(100,y+52,m,20,c='#5c5f68'); s.t(420,y+20,tm,17,c='#5c5f68'); s.add(f'{n} {m} {tm}',(0,y,W,y+96)); y+=96
    s.d.rounded_rectangle((440,1060,512,1132),20,fill='#0a7a55'); s.d.line([(476,1080),(476,1112)],fill='white',width=6); s.d.line([(460,1096),(492,1096)],fill='white',width=6); s.add('New chat',(440,1060,512,1132)); return s
def chat(typed='',sent=False):
    s=S('Chatter','#efe9e1'); s.back(); s.d.ellipse((84,58,132,106),fill='#c9d8d2'); s.t(144,64,'Family',26,True); s.add('Family',(80,54,330,110))
    s.d.rounded_rectangle((348,72,378,94),4,outline='#222',width=4); s.d.polygon([(382,83),(396,73),(396,93)],fill='#222'); s.add('Video call',(340,54,404,110)); s.d.arc((424,66,456,98),40,230,fill='#222',width=6); s.add('Voice call',(412,54,468,110)); s.dots(500,66); s.add('More options',(480,54,536,110))
    def bub(x,y,w,txt,c): s.d.rounded_rectangle((x,y,x+w,y+56),14,fill=c); s.t(x+16,y+14,txt,22)
    bub(20,140,250,'Papa: dinner is ready','white'); bub(260,216,240,'Coming in 5 min','#d6f5cf')
    if sent: bub(300,292,200,'good night','#d6f5cf')
    s.d.rounded_rectangle((16,1090,446,1150),30,fill='white'); s.t(44,1106,typed or 'Message',24,c='#1b1b1f' if typed else '#8a8d95'); s.add('Message',(16,1090,446,1150),'box',typed)
    s.d.ellipse((462,1088,526,1152),fill='#0a7a55')
    if typed: s.d.polygon([(482,1104),(514,1120),(482,1136),(488,1120)],fill='white')
    else: s.d.rounded_rectangle((488,1102,500,1126),6,fill='white'); s.d.line([(494,1128),(494,1138)],fill='white',width=3)
    s.add('Send' if typed else 'Voice message',(462,1088,526,1152)); return s
def shop(results):
    s=S('ShopNow'); s.back(); s.d.rounded_rectangle((84,54,520,110),12,fill='#f0f1f5',outline='#999'); s.t(104,68,'running shoes' if results else 'Search for products',22,c='#1b1b1f' if results else '#8a8d95'); s.add('Search for products',(84,54,520,110),'box','running shoes' if results else '')
    if results:
        for i,(n,p) in enumerate([('Swift Runner','Rs 2,499'),('Trail Max','Rs 3,199'),('City Jog','Rs 1,299'),('Pro Sprint','Rs 5,999')]):
            y=140+i*180; s.d.rounded_rectangle((20,y,520,y+164),14,outline='#ccc',width=2); s.d.rounded_rectangle((36,y+16,166,y+148),10,fill=['#ffd8a8','#b2f2bb','#a5d8ff','#eebefa'][i]); s.t(190,y+34,n,26,True); s.t(190,y+80,p,26,c='#0b7285'); s.add(f'{n} {p}',(20,y,520,y+164))
    else:
        s.t(28,140,'Recent searches',22,True)
        for i,n in enumerate(['water bottle','phone cover','office chair']): s.t(60,190+i*60,n,22); s.add(n,(0,176+i*60,W,236+i*60))
    return s
def player():
    s=S('Tunes','#1a1423'); s.d.text((22,12),'9:41',font=font(20,True),fill='white'); w='white'
    s.d.line([(30,74),(46,90),(62,74)],fill=w,width=4); s.add('Close player',(14,54,78,110)); s.dots(500,66); [s.d.ellipse((500,66+i*12,506,72+i*12),fill=w) for i in range(3)]; s.add('More options',(480,54,536,110))
    s.d.rounded_rectangle((60,150,480,570),20,fill='#7048e8'); s.t(60,620,'Kesariya',34,True,w); s.t(60,668,'Arijit Singh',22,c='#c9c2d8'); 
    s.d.polygon([(456,676),(436,652),(438,640),(448,636),(456,644),(464,636),(474,640),(476,652)],outline=w); s.d.line([(456,676),(436,652),(438,640),(448,636),(456,644),(464,636),(474,640),(476,652),(456,676)],fill=w,width=3); s.add('Like',(424,624,488,688))
    s.d.line([(60,760),(480,760)],fill='#6b6480',width=6); s.d.line([(60,760),(200,760)],fill=w,width=6); s.d.ellipse((192,752,208,768),fill=w); s.add('Seek bar',(60,744,480,776))
    s.d.line([(50,850),(90,890)],fill=w,width=4); s.d.line([(50,890),(90,850)],fill=w,width=4); s.add('Shuffle',(36,836,104,904))
    s.d.polygon([(190,850),(190,890),(158,870)],fill=w); s.d.line([(154,850),(154,890)],fill=w,width=5); s.add('Previous',(140,836,204,904))
    s.d.ellipse((222,822,318,918),fill=w); s.d.rectangle((252,848,264,892),fill='#1a1423'); s.d.rectangle((276,848,288,892),fill='#1a1423'); s.add('Pause',(222,822,318,918))
    s.d.polygon([(350,850),(350,890),(382,870)],fill=w); s.d.line([(386,850),(386,890)],fill=w,width=5); s.add('Next',(336,836,400,904))
    s.d.arc((446,850,490,890),0,300,fill=w,width=4); s.add('Repeat',(434,836,502,904)); return s
# goal, steps done, screen, accepted: labels to tap, or type:/scroll/done
STEPS=[('Turn on dark theme',['open Settings'],settings,['Display']),('Turn on dark theme',['open Settings','tap Display'],lambda:display(False),['Dark theme']),('Turn on dark theme',['open Settings','tap Display','tap Dark theme'],lambda:display(True),['done']),
('Turn on Bluetooth',['open Settings'],settings,['Connected devices']),('Turn on airplane mode',['open Settings','tap Network & internet'],network,['Airplane mode']),
('Turn on the hotspot',['open Settings'],settings,['Network & internet']),('Turn on the hotspot',['open Settings','tap Network & internet'],network,['Hotspot']),
('Send good night to the Family chat',['open Chatter'],chats,['Family']),('Send good night to the Family chat',['open Chatter','tap Family'],lambda:chat(),['type:good night','Message']),('Send good night to the Family chat',['open Chatter','tap Family','type good night'],lambda:chat('good night'),['Send']),('Send good night to the Family chat',['open Chatter','tap Family','type good night','tap Send'],lambda:chat('',True),['done']),
('Open the chat with Office team',['open Chatter'],chats,['Office team']),('Start a new chat',['open Chatter'],chats,['New chat']),
('Search for running shoes in ShopNow',['open ShopNow'],lambda:shop(False),['type:running shoes','Search for products']),('Open the cheapest running shoes',['open ShopNow','type running shoes'],lambda:shop(True),['City Jog']),
('Pause the music',['open Tunes'],player,['Pause']),('Play the next song',['open Tunes'],player,['Next']),('Like this song',['open Tunes'],player,['Like']),
('Check how much storage is free',['open Settings'],settings,['Storage','done']),('Change the system language',['open Settings'],settings,['scroll','Search settings'])]
if __name__=='__main__':
    import os; os.makedirs('keep',exist_ok=True)
    ims=[f().im.resize((270,600)) for _,_,f,_ in STEPS]; sh=Image.new('RGB',(276*10,606*2),'#888')
    for i,m in enumerate(ims): sh.paste(m,((i%10)*276,(i//10)*606))
    sh.save('keep/screens.png')
