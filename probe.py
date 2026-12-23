import json,urllib.parse
from playwright.sync_api import sync_playwright
LINKS="""()=>{var o=[];document.querySelectorAll('a[href]').forEach(a=>{var t=(a.innerText||'').trim().replace(/\\s+/g,' ');if(t.length>12)o.push([t.slice(0,90),a.href.slice(0,300)])});return o.slice(0,60)}"""
TEXT="""()=>{var b=null;document.querySelectorAll('article,main,[role=main]').forEach(e=>{var t=e.innerText||'';if(t.length>400&&(!b||t.length>b.length))b=t});return (b||document.body.innerText||'').slice(0,12000)}"""
SHOP="""(s)=>{var o=[];document.querySelectorAll(s).forEach(e=>{var t=(e.innerText||'').trim();var a=e.querySelector('a[href]')||e.closest('a[href]');if(/₹/.test(t))o.push([t.slice(0,300).replace(/\\n+/g,' | '),a?a.href.slice(0,120):''])});return o.slice(0,8)}"""
with sync_playwright() as p:
    b=p.chromium.launch(); c=b.new_context(**p.devices['Pixel 7'],locale='en-IN'); g=c.new_page()
    def go(u):
        try: r=g.goto(u,timeout=30000,wait_until='domcontentloaded'); g.wait_for_timeout(2500); print('\n==',u[:90],r.status if r else None,'|',g.title()[:80],'|',g.url[:90],flush=True); return True
        except Exception as e: print('\n==',u[:90],'ERR',str(e)[:150],flush=True)
    q=urllib.parse.quote('best time to visit Coorg')
    for e in ('https://html.duckduckgo.com/html/?q=','https://lite.duckduckgo.com/lite/?q=','https://duckduckgo.com/?q=','https://www.bing.com/search?q=','https://search.brave.com/search?q=','https://www.google.com/search?q=','https://en.wikipedia.org/w/index.php?search='):
        if go(e+q):
            L=g.evaluate(LINKS); print(len(L)); [print('  ',x) for x in L[:9]]; print('  text:',g.evaluate(TEXT)[:200].replace('\n',' / '))
    for u in ('https://en.wikipedia.org/wiki/Kodagu_district','https://www.makemytrip.com/tripideas/places/coorg'):
        if go(u): t=g.evaluate(TEXT); print(len(t),t[:300].replace('\n',' / '))
    q=urllib.parse.quote('Sony WH-CH520')
    for u,s in (('https://www.amazon.in/s?k=','[data-component-type="s-search-result"]'),('https://www.amazon.in/s?k=','[data-asin]:not([data-asin=""])'),('https://www.flipkart.com/search?q=','[data-id]'),('https://www.flipkart.com/search?q=','a[href*="/p/"]'),('https://www.croma.com/searchB?q=','li.product-item'),('https://www.reliancedigital.in/products?q=','a[href*="/product/"]')):
        if go(u+q): R=g.evaluate(SHOP,s); print(s,len(R)); [print('  ',x) for x in R[:5]]; print('  text:',g.evaluate(TEXT)[:250].replace('\n',' / '))
