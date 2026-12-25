"""Stands in for the RetailMind server: hands three questions to the phone and writes down what comes back."""
import json, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

SCHEMA = """TABLE shop.categories (id INT PK, name VARCHAR)
TABLE shop.products (id INT PK, name VARCHAR, category_id INT FK->categories.id, brand VARCHAR, price DECIMAL, cost DECIMAL)
TABLE shop.stores (id INT PK, name VARCHAR, city VARCHAR, country VARCHAR)
TABLE shop.customers (id INT PK, city VARCHAR, loyalty_tier VARCHAR, signup_date DATE)
  -- loyalty_tier values: 'bronze', 'silver', 'gold', 'platinum'
TABLE shop.orders (id INT PK, customer_id INT FK->customers.id, store_id INT FK->stores.id, order_date TIMESTAMP, status VARCHAR, discount DECIMAL, total DECIMAL)
  -- status values: 'completed', 'returned', 'cancelled'
TABLE shop.order_items (id INT PK, order_id INT FK->orders.id, product_id INT FK->products.id, quantity INT, unit_price DECIMAL, line_total DECIMAL)"""
QUESTIONS = [
    ("You write one read-only PostgreSQL query that answers the question. Use only these tables:\n" + SCHEMA +
     "\nCount only orders where status = 'completed'. For revenue by category add up line_total. "
     "Give every number a clear name. Reply with the SQL only, no explanation.", "Revenue by category in the last 30 days, highest first", 400),
    ('You choose a tool for a retail analyst. Tools:\n- scorecard: how the business is doing\n- lost_sales: sales lost from empty shelves\n'
     '- replenishment: what stores should reorder now\n- promotions: whether offers added sales\n- sales_drivers: why sales went up or down\n'
     'Reply with one JSON object and nothing else: {"steps": [{"tool": "name"}]}', "What should we reorder this week?", 200),
    ("You are a retail analyst. Answer from the facts in at most two short sentences. Copy numbers exactly.\nFacts: total revenue 4,169,664.67; "
     "Electronics 1,217,542.08 (29.2%); Toys 433,645.13 (10.4%).", "What was our total revenue and which category led?", 200),
]
state = {"asked": 0, "key": None, "answers": []}
lock = threading.Lock()
given = {}


def save():
    with open("desk-seen.json.part", "w") as f: json.dump(state, f)
    import os; os.replace("desk-seen.json.part", "desk-seen.json")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def reply(self, code, body=None):
        data = json.dumps(body).encode() if body is not None else b""
        self.send_response(code); self.send_header("Content-Length", str(len(data))); self.send_header("Content-Type", "application/json"); self.end_headers(); self.wfile.write(data)

    def do_GET(self):
        if urlparse(self.path).path != "/v1/device/work": return self.reply(404)
        with lock:
            state["asked"] += 1; state["key"] = (self.headers.get("Authorization") or "").removeprefix("Bearer "); state["query"] = urlparse(self.path).query; save()
            n = len(given)
            job = None
            if n < len(QUESTIONS):
                system, prompt, most = QUESTIONS[n]; job = {"id": f"job{n}", "system": system, "prompt": prompt, "max_tokens": most, "temperature": 0.0}; given[job["id"]] = (time.time(), prompt)
        if job: return self.reply(200, job)
        time.sleep(20); self.reply(204)

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
        with lock:
            began, prompt = given.get(self.path.rsplit("/", 1)[-1], (time.time(), "?")); state["answers"].append({**body, "prompt": prompt, "seconds": round(time.time() - began, 1)}); save()
        self.reply(200, {"accepted": True})

    def log_message(self, *a): pass


save()
ThreadingHTTPServer(("127.0.0.1", 8765), Handler).serve_forever()
