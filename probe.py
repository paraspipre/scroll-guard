import json,urllib.parse
from playwright.sync_api import sync_playwright
LINKS="""()=>{var o=[];document.querySelectorAll('a[href]').forEach(a=>{var t=(a.innerText||'').trim().replace(/\\s+/g,' ');if(t.length>12)o.push([t.slice(0,90),a.href.slice(0,300)])});return o.slice(0,60)}"""
TEXT="""()=>{var b=null;document.querySelectorAll('article,main,[role=main]').forEach(e=>{var t=e.innerText||'';if(t.length>400&&(!b||t.length>b.length))b=t});return (b||document.body.innerText||'').slice(0,12000)}"""
SHOP="""(s)=>{var o=[];document.querySelectorAll(s).forEach(e=>{var t=(e.innerText||'').trim();var a=e.querySelector('a[href]')||e.closest('a[href]');if(/₹/.test(t))o.push([t.slice(0,300).replace(/\\n+/g,' | '),a?a.href.slice(0,120):''])});return o.slice(0,8)}"""
with sync_playwright() as p:
    b=p.chromium.launch(); c=b.new_context(**p.devices['Pixel 7'],locale='en-IN'); g=c.new_page()
    def go(u):
        global g
        try: r=g.goto(u,timeout=30000,wait_until='domcontentloaded'); g.wait_for_timeout(2500); print('\n==',u[:90],r.status if r else None,'|',g.title()[:80],'|',g.url[:90],flush=True); return True
        except Exception as e: print('\n==',u[:90],'ERR',str(e)[:150],flush=True)
    q=urllib.parse.quote('Sony WH-CH520')
    AUTO=r"""(function(){var o=[];document.querySelectorAll('div,span').forEach(function(e){if(e.children.length||!/₹\s?[\d,]{3,}/.test(e.textContent))return;var p=e;for(var i=0;i<12;i++){p=p.parentElement;if(!p)return;var t=p.innerText||'';if((t.match(/₹/g)||[]).length>5||t.length>800)return;if(t.split('\n').some(function(l){return l.trim().length>18&&l.indexOf('₹')<0})){if(o.indexOf(p)<0)o.push(p);return}}});return o})()"""
    for q in ('Sony WH-CH520','iPhone 16','Prestige pressure cooker 5 litre'):
        g=c.new_page()
        if go('https://www.flipkart.com/search?q='+urllib.parse.quote(q)):
            R=g.evaluate("()=>"+AUTO+".map(function(e){var a=e.querySelector('a[href]')||e.closest('a[href]');return [(e.innerText||'').trim().slice(0,400).replace(/\\n+/g,' | '),a?a.href:location.href]})"); print(len(R)); [print('  ',x) for x in R[:9]]
