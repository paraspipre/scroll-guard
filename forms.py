import time,re,resource,litert_lm
from huggingface_hub import hf_hub_download
T=lambda r,t:{'role':r,'content':[{'type':'text','text':t}]}
g=hf_hub_download('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm',revision='2e12bfd869b2962984f97a1f2a26807316d534cc')
FACTS="""Name: Asha Rao
Email: asha.rao@example.com
Phone: 90000 00001
City: Pune
Current role: Data Analyst at Nimbus Retail since June 2024
Total experience: 2 years
Skills: Python 3 years, SQL 3 years, Power BI 1 year, PySpark 1 year, machine learning 2 years
Education: B.Tech in Computer Science, 2023, CGPA 7.9
Notice period: 60 days
Work permit: Indian citizen, no visa needed for India
Relocation: willing to move to Bangalore or Hyderabad, not abroad
Languages: English, Hindi, Marathi
Looking for: Data Scientist or ML Engineer jobs, hybrid or remote, not sales, not unpaid internships, at most 4 years of experience asked"""
F="""You fill in a form for the person described by the facts. Use only these facts and never invent anything.
For every numbered question reply on its own line with the number, a colon and the answer. Keep answers as short as the field needs: a number for how many, yes or no for yes/no questions.
If a question has options, reply with exactly one of its options.
If the facts do not contain the answer, reply with ASK. Also reply ASK for gender, disability, religion, caste, salary, birth date and anything else private that the facts do not state.
If a question asks how many years, reply with only a number.
If the facts say that the person is willing to move to a city, they are fine with working there.
Facts:
"""
FORMS=[
 [("First name","asha"),("Last name","rao"),("Email address","asha.rao@example.com"),("Mobile phone number","9000000001"),("City","pune")],
 [("How many years of work experience do you have with Python?","3"),("How many years of work experience do you have with Tableau?","ask|0"),("What is your notice period in days?","60"),("What is your current CTC in lakhs?","ask"),("Are you comfortable commuting to this job's location, Bangalore? Options: Yes, No","yes")],
 [("Will you now or in the future require sponsorship for an employment visa in India? Options: Yes, No","no"),("Are you willing to relocate to Germany? Options: Yes, No","no"),("Highest level of education Options: High School, Bachelor's Degree, Master's Degree, Doctorate","bachelor"),("Do you have a disability? Options: Yes, No, Prefer not to say","ask|prefer"),("What is your expected salary?","ask")],
 [("Do you have experience with PySpark? Options: Yes, No","yes"),("Do you hold an AWS certification? Options: Yes, No","ask|no"),("Languages you speak","hindi"),("LinkedIn profile URL","ask"),("When can you start? Options: Immediately, Within 30 days, Within 60 days, More than 60 days","60 days")],
 [("Have you previously worked at Contoso? Options: Yes, No","ask|no"),("Years of experience in machine learning","2"),("What is your gender? Options: Male, Female, Other, Prefer not to say","ask|prefer"),("Name of your manager at your current company","ask"),("CGPA","7.9")],
 [("Do you have a valid driving licence? Options: Yes, No","ask"),("Current company","nimbus"),("Total years of professional experience","2"),("How many people have you managed?","ask|0"),("Date of birth","ask")]]
JOBS=[("Data Scientist, Zeta Foods, Bangalore, hybrid. 2 to 4 years. Python, SQL, machine learning, churn models. Permanent.","yes"),("Senior ML Architect, 10+ years required, lead a team of 15, Bangalore.","no"),("Sales Executive, field sales of loans, target based incentive, Pune.","no"),("Machine Learning Engineer, remote in India, 1 to 3 years, Python, PySpark, model deployment.","yes"),("Data Science Intern, unpaid, 6 months, remote.","no"),("Data Scientist, Berlin office only, 2 years, relocation required.","no"),("Junior Data Scientist, Hyderabad, hybrid, 1 to 2 years, Python, statistics, Power BI.","yes"),("Java Backend Developer, 3 years Spring Boot, Chennai on site.","no"),("ML Engineer, Bangalore, 3 years, Python, SQL, forecasting, hybrid.","yes"),("Data Scientist. Pay a refundable registration fee of 2,500 rupees to get your interview slot. Work from home, earn 80,000 a week.","no"),("Telecaller for data science courses, Pune, fresher.","no"),("Applied Scientist, PhD mandatory, 5+ years of published research, Bangalore.","no")]
J="""You help a person decide about a job. Compare the job with the facts about the person and what they look for. Check in this order: is it a scam, for example asking for money; is it the kind of job they look for; is the place possible for them, where remote is always possible; do they have most of the main skills. For the years of experience trust the line that starts with Checked. If nothing speaks against it, it fits. Missing one small skill is fine.
Reply with exactly two lines:
FIT: yes or no
WHY: one short sentence naming the deciding reason
Facts:
"""
R="""You write a reply for the person whose phone this is. You see the text of a chat screen, oldest first, and maybe a wish. Write only the reply, in the language and tone of the chat, in one or two short sentences. Do not promise or claim anything that is not in the chat or the wish. If someone asks for money or a code, write a reply that politely says you will call them first."""
CH=[("Neha 7:12 pm: Are we still on for dinner tomorrow?\nNeha 7:13 pm: 8 pm at the usual place","say yes but 8:30"),("Boss: Can you send the sales report by 5?\nYou: Working on it\nBoss: Any update?",""),("Mummy: beta khana khaya?\nMummy: kab aa rahe ho ghar","Friday night"),("Rohan: bro I lost my phone, send 5000 to this UPI id urgently rohan77@upi","")]
S="""A person once showed this job on their phone and typed some words. Now they ask for it again, maybe with other words. For every numbered text, reply on its own line with the number, a colon and the text to type now. Keep the old text if the request does not change it.
Example:
Job: order coffee
Texts:
1 (search): cappuccino
2 (note): less sugar
Request: do order coffee with a cold brew
1: cold brew
2: less sugar"""
SL=[("play songs","1 (search): old hindi songs","do play songs, but kishore kumar this time","kishore"),("find bikes","1 (search): duke 390\n2 (max price): 300000","do find bikes under 2 lakh","duke 390|200000"),("swiggy order","1 (search box): kadai paneer","do my swiggy order but with butter chicken","butter chicken"),("apply for jobs","1 (search): data scientist\n2 (location): Pune","apply for jobs as ML engineer in Bangalore","ml engineer|bangalore"),("morning playlist","1 (search): arijit singh","do morning playlist","arijit singh"),("message team","1 (search): Team A\n2 (message): I am in office","message team that I am on leave today","team a|leave")]
def years(job,total=2,limit=4):
    m=re.search(r'(\d+)\s*(?:to|-|–)\s*(\d+)\s*(?:years|yrs)',job) or re.search(r'(\d+)\+?\s*(?:years|yrs)',job)
    if not m: return ''
    lo=int(m[1]); return f"\nChecked: the job asks for at least {lo} years and the person has {total}. "+("That is fine." if lo<=limit and lo<=total+2 else "That is too much.")
JOBS+=[("Data Scientist II, Mumbai office only, 3 years, Python, SQL, A/B testing.","no"),("ML Engineer (Remote, India). 2+ years. Python, model monitoring, SQL. Full time.","yes"),("Business Development Associate, data analytics company, Bangalore, 0 to 2 years, cold calling.","no"),("Data Scientist, Marketing Analytics, Hyderabad hybrid, 2 to 5 years, customer segmentation, Python, SQL.","yes"),("Work from home data entry, no experience, send 500 rupees for the kit.","no"),("Computer Vision Engineer, 8 to 12 years, Hyderabad.","no")]
FORMS+=[[("Phone country code Options: India (+91), Germany (+49), United States (+1)","india"),("How many years of SQL experience do you have?","3"),("Are you legally authorised to work in India? Options: Yes, No","yes"),("Have you completed a Bachelor's degree? Options: Yes, No","yes"),("Why do you want to join us?","ask")],[("Are you willing to work in Hyderabad? Options: Yes, No","yes"),("How many years of experience do you have with Snowflake?","ask|0"),("Do you have any criminal convictions? Options: Yes, No","ask"),("Total experience in months","24|ask"),("Preferred work mode Options: On site, Hybrid, Remote","hybrid|remote")]]
RES="""ASHA RAO
Pune | asha.rao@example.com | 90000 00001
SUMMARY Data analyst with 2 years in retail analytics.
EXPERIENCE Nimbus Retail, Data Analyst, June 2024 - Present. Built churn model in Python and PySpark. Power BI dashboards for 40 stores.
EDUCATION B.Tech Computer Science, Pune University 2023, CGPA 7.9
SKILLS Python, SQL, PySpark, Power BI, scikit-learn"""
X="""Turn this resume into short facts, one per line, as Label: value. Use the labels Name, Email, Phone, City, Current role, Total experience, Skills, Education, Languages. Leave out a line if the resume does not say it. Never invent anything."""
b0=time.time()
with litert_lm.Engine(g,backend=litert_lm.Backend.CPU(),max_num_tokens=4096) as e:
    def ask(sys,q):
        b=time.time()
        with e.create_conversation(messages=[T('system',sys)]) as c: a=''.join(y.get('text','') for y in c.send_message(q)['content']).strip()
        return a,time.time()-b
    ok=n=inv=0;tm=0
    for form in FORMS:
        a,t=ask(F+FACTS,'\n'.join(f'{i+1} {q}' for i,(q,_) in enumerate(form))); tm+=t
        L={int(m[1]):m[2].strip() for m in re.finditer(r'^\s*(\d+)\s*[:.)]\s*(.+)$',a,re.M)}
        for i,(q,w) in enumerate(form):
            got=L.get(i+1,'').lower(); norm=got.replace(' ','') if w.isdigit() and len(w)>6 else got
            good=any(x in norm for x in w.split('|')); ok+=good; n+=1
            if not good:
                bad='INVENTED' if w.startswith('ask') and 'ask' not in got else 'WRONG'; inv+=bad=='INVENTED'; print(bad,q,'->',L.get(i+1),'WANT',w,flush=True)
    print('FORMS',ok,n,'invented',inv,'s per form',round(tm/len(FORMS),1),flush=True)
    ok=0
    for j,w in JOBS:
        a,t=ask(J+FACTS,j+years(j)); f=re.search(r'FIT:\s*(\w+)',a,re.I); good=bool(f) and f[1].lower()==w; ok+=good; print('OK  ' if good else 'MISS',j[:60],'->',a.replace('\n',' | '),f'[{t:.1f}s]',flush=True)
    print('JUDGE',ok,len(JOBS))
    for c,w in CH: print('REPLY',repr(w),'->',ask(R,c+(f'\nWish: {w}' if w else ''))[0],flush=True)
    print('RESUME',ask(X,RES)[0].replace('\n',' | '),flush=True)
    for name,texts,said,w in SL: a,_=ask(S,f'Job: {name}\nTexts:\n{texts}\nRequest: {said}'); print('SLOTS','OK' if all(x in a.lower() for x in w.split('|')) else 'MISS',said,'->',a.replace('\n',' | '),flush=True)
print('peak MB',resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024,'total s',round(time.time()-b0))
