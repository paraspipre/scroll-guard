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
    for u,s in (('https://www.amazon.in/s?k=','[data-component-type="s-search-result"]'),('https://www.amazon.in/s?k=','[data-asin]:not([data-asin=""])'),('https://www.flipkart.com/search?q=','[data-id]'),('https://www.flipkart.com/search?q=','a[href*="/p/"]'),('https://www.croma.com/searchB?q=','li.product-item'),('https://www.reliancedigital.in/products?q=','a[href*="/product/"]')):
        g=c.new_page()
        if go(u+q): R=g.evaluate(SHOP,s); print(s,len(R)); [print('  ',x) for x in R[:6]]; print('  ids',g.evaluate("()=>{var m={};document.querySelectorAll('*').forEach(e=>{if(/^₹\\s?[\\d,]+/.test((e.innerText||'').trim())&&e.children.length==0){var p=e;for(var i=0;i<9&&p;i++){p=p.parentElement;if(p)for(var a of p.attributes)if(/data|^id$|href/.test(a.name)){var k=p.tagName+'['+a.name+']';m[k]=(m[k]||0)+1}}}});return Object.entries(m).sort((a,b)=>b[1]-a[1]).slice(0,10)}")); print('  text:',g.evaluate(TEXT)[:250].replace('\n',' / '))
