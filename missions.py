import time,re,litert_lm
from huggingface_hub import hf_hub_download
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
P="""You turn a request into a short plan for a phone assistant. Write one step per line and nothing else. Use only these steps:
research|question  (reads several web pages and answers the question)
prices|product  (compares the price of one product on shopping sites)
missed  (sums up the notifications)
message|person|text  (sends a WhatsApp message)
remind|HH:MM|text  (sets a reminder at a time, 24 hour clock)
open|app
do|app|goal  (uses an app for anything that no other step covers)
Write RESULT as the text where a step should pass on what the step before found out.
Only write steps that were asked for, in the order they were asked. If the request names no person, there is no message step.
Examples:
find out which phone has the best camera under 20000 and tell Meera -> research|which phone has the best camera under 20000
message|Meera|RESULT
compare the price of boAt Airdopes 141 -> prices|boAt Airdopes 141
check what I missed and remind me at 7 in the evening to reply -> missed
remind|19:00|reply
turn on dark mode in Settings then message Arun done -> do|Settings|turn on dark mode
message|Arun|done
Request:"""
PL=[("compare prices of Sony WH-CH520 headphones and send the best one to Paras on WhatsApp",["prices\\|.*ch520","message\\|paras\\|result"]),
("research the best time to visit Coorg and send it to Riya",["research\\|.*coorg","message\\|riya\\|result"]),
("what did I miss, then remind me at 9 pm to call mom",["missed","remind\\|21:00\\|.*mom"]),
("find out if creatine is safe",["research\\|.*creatine"]),
("message Rahul I'm running late and set a reminder for 6:30 pm to buy milk",["message\\|rahul\\|.*late","remind\\|18:30\\|.*milk"]),
("check the price of iPhone 16 on Amazon and Flipkart, tell me and also tell Neha",["prices\\|.*iphone 16","message\\|neha\\|result"]),
("open Spotify and message Karan let's go",["open\\|spotify","message\\|karan\\|.*go"]),
("look up how to remove coffee stains from a shirt",["research\\|.*stain"]),
("turn on do not disturb in settings and remind me at 7 am to turn it off",["do\\|settings\\|.*disturb","remind\\|07:00\\|.*off"]),
("research three cheap weekend trips from Bangalore and send the answer to Amit then remind me tomorrow at 10 am to book",["research\\|.*bangalore","message\\|amit\\|result","remind\\|10:00\\|.*book"]),
("which is cheaper right now, the Kindle Paperwhite on Amazon or Flipkart",["prices\\|.*paperwhite"]),
("mute the chat with Office Group in WhatsApp",["do\\|whatsapp\\|.*mute"]),
("sab notifications dekh ke batao kya important hai",["missed"]),
("Sony headphones ka price compare karo aur Paras ko bhejo",["prices\\|.*sony","message\\|paras\\|result"]),
("find out who won the last cricket world cup and text it to Dad and Rohan",["research\\|.*cricket","message\\|dad\\|result","message\\|rohan\\|result"]),
("remind me at half past five to go to the gym",["remind\\|(17|05):30\\|.*gym"])]
N="""You read one web page to help answer a question. Write at most three short facts from the page that help to answer it, one per line. Copy numbers, names and dates exactly as the page has them. Use only the page and add nothing you know yourself. If the page doesn't help, write only NOTHING.
Question: """
PAGES=[("best time to visit Coorg","Coorg travel guide\nHome\nHotels\nSign in\nCoorg, also called Kodagu, lies in Karnataka at about 1,100 metres.\nOctober to March is the most pleasant time, with 15 to 25 degrees and clear mornings.\nJune to September brings heavy monsoon rain and leeches on the trails, but waterfalls such as Abbey Falls are at their fullest.\nCoffee blossoms in March and April.\nBook now and save 20 percent on homestays\nCookie settings","october|march"),
("best time to visit Coorg","Top 10 phones of the year\nThe Pixel 11 has a 50 megapixel camera\nSubscribe to our newsletter\nBattery life compared","NOTHING"),
("how much protein does a person need per day","Nutrition basics\nLog in\nHealthy adults need about 0.8 grams of protein per kilogram of body weight each day.\nPeople who lift weights often aim for 1.6 grams per kilogram.\nLentils contain 9 grams per 100 grams cooked.\nAdvertisement","0.8"),
("is creatine safe","Creatine: what research says\nStudies of up to five years found no harm in healthy adults at 3 to 5 grams a day.\nIt can cause water retention of 1 to 2 kilograms at the start.\nPeople with kidney disease should ask a doctor first.\nRelated articles","kidney|3 to 5"),
("who won the last cricket world cup","Page not available in your region. Enable JavaScript and disable your ad blocker to continue.","NOTHING")]
C="""You answer a question from numbered notes that were read on web pages. Use only the notes. After each statement write the number of its note in square brackets, like [1]. If the notes disagree, say so. If they do not answer the question, say that plainly. At most four short sentences, no list.
Question: """
CO=[("best time to visit Coorg","1 October to March is the most pleasant time, with 15 to 25 degrees.\n1 June to September brings heavy monsoon rain.\n2 The best months are November to February.\n3 Hotels are cheapest in July."),
("how much protein does a person need per day","1 Healthy adults need about 0.8 grams per kilogram of body weight each day.\n2 Adults should eat 1.2 grams per kilogram daily."),
("which bank gives the highest savings rate","1 A savings account keeps money safe.\n2 Banks change their rates often.")]
M="""You see numbered phone notifications. Reply with only the numbers of those that need this person's attention today, separated by commas, or NONE. Needed: a real person wrote or called, a delivery or trip today, an appointment, a bill or deadline, a security warning. Not needed: offers, ads, likes, follows, news, game and app suggestions, weather, music, app updates."""
NO=[("1 WhatsApp: Mom: Call me when you are free\n2 Myntra: Flat 60% off ends tonight\n3 Instagram: riya_k liked your reel\n4 Phone: Missed call from Rahul Verma\n5 YouTube: New video from Tech Burner","1,4"),
("1 Swiggy: Hungry? Get 50% off\n2 Delhivery: Your parcel arrives today between 2 and 5 pm\n3 LinkedIn: 5 people viewed your profile\n4 Google Calendar: Dentist at 6:00 pm\n5 Candy Crush: Your lives are full","2,4"),
("1 Zomato: Craving biryani?\n2 Spotify: Your daily mix is ready\n3 Inshorts: Markets close higher","none"),
("1 Google: New sign in on Windows. Was this you?\n2 BESCOM: Electricity bill due tomorrow\n3 Netflix: A new season is here\n4 Slack: Anita: can you review the deck before 4?\n5 Weather: 27 degrees, partly cloudy","1,2,4")]
B="""You get a product and numbered shop listings. Reply with only the numbers of the listings that are this product itself, separated by commas, or NONE. Leave out cases, covers, cables, spare parts and other accessories, other models, and used or refurbished ones. Colour doesn't matter. If the product names no exact model, any new product of that kind and brand counts."""
SH=[("Sony WH-CH520","1 Sony WH-CH520 Wireless On-Ear Headphones, Black\n2 Hard case for Sony WH-CH520 WH-CH720N\n3 Sony WH-CH720N Noise Cancelling Headphones\n4 Sony WH-CH520 Wireless Bluetooth Headphones Blue\n5 Replacement ear pads for Sony WH-CH520","1,4"),
("iPhone 16","1 Apple iPhone 16 (128 GB) - Black\n2 Apple iPhone 16 Pro Max 256 GB\n3 Spigen Cover for iPhone 16\n4 Apple iPhone 15 (128 GB)\n5 (Refurbished) Apple iPhone 16 128 GB\n6 Apple iPhone 16e (128 GB)","1"),
("Kindle Paperwhite","1 Amazon Kindle Paperwhite 16 GB, 7 inch display\n2 Fabric cover for Kindle Paperwhite\n3 Kindle Scribe 64 GB\n4 Screen guard for Kindle Paperwhite 7 inch","1"),
("Prestige pressure cooker 5 litre","1 Prestige Svachh 5 Litre Aluminium Pressure Cooker\n2 Hawkins Contura 5 Litre Pressure Cooker\n3 Prestige gasket for 5 litre cooker\n4 Prestige Popular 3 Litre Pressure Cooker","1")]
with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
    def ask(s,q):
        with e.create_conversation(messages=[T('system',s)]) as c: return ''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
    ok=0
    for q,w in PL:
        a=ask(P,q); L=[l.strip().lower() for l in a.splitlines() if l.strip()]; good=len(L)==len(w) and all(re.search('^'+x,l) for x,l in zip(w,L)); ok+=good; print('OK  ' if good else 'MISS','PLAN',q,'->',' / '.join(L),flush=True)
    print('PLAN',ok,len(PL))
    for q,p,w in PAGES: a=ask(N+q,p); print('OK  ' if any(x.lower() in a.lower() for x in w.split('|')) else 'MISS','PAGE',q,'->',a.replace('\n',' / '),flush=True)
    for q,p in CO: print('COMBINE',q,'->',ask(C+q,p).replace('\n',' / '),flush=True)
    for kind,s,rows in (('MISSED',M,NO),('SHOP',B,None)):
        for r in (rows or [(f'Product: {p}\n{l}',w) for p,l,w in SH]): a=ask(s,r[0]); f=','.join(re.findall(r'\d+',a)) or 'none'; print('OK  ' if f==r[1] else 'MISS',kind,r[1],'->',a.replace('\n',' / '),flush=True)
