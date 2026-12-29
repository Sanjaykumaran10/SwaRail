"""Repeatable HTTP search benchmark for a running local SwaRail stack."""
import argparse
import concurrent.futures
import datetime
import json
import math
import time
import urllib.parse
import urllib.request
from zoneinfo import ZoneInfo

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("--base", default="http://127.0.0.1:8080")
p.add_argument("--requests", type=int, default=200)
p.add_argument("--workers", type=int, default=10)
p.add_argument("--label", default="search")
args = p.parse_args()
if args.requests < 1 or args.workers < 1:
    p.error("requests and workers must be positive")
date = datetime.datetime.now(ZoneInfo("Asia/Kolkata")).date() + datetime.timedelta(days=1)
url = args.base.rstrip("/") + "/api/trains/search?" + urllib.parse.urlencode(
    {"from": "SMVB", "to": "TUP", "date": date.isoformat()}
)
def request(_):
    start = time.perf_counter()
    with urllib.request.urlopen(url, timeout=20) as response:
        body = json.load(response)
    if not isinstance(body, list) or not body:
        raise ValueError("Expected nonempty train result")
    return (time.perf_counter() - start) * 1000, body

expected = request(0)[1]
for _ in range(20):
    assert request(0)[1] == expected
start = time.perf_counter()
with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
    results = list(pool.map(request, range(args.requests)))
elapsed = time.perf_counter() - start
assert all(body == expected for _, body in results), "Inconsistent search results"
latency = sorted(ms for ms, _ in results)
print(json.dumps({"label": args.label, "requests": args.requests, "workers": args.workers,
    "p50_ms": round(latency[math.ceil(len(latency)*.5)-1], 3),
    "p95_ms": round(latency[math.ceil(len(latency)*.95)-1], 3),
    "requests_per_second": round(args.requests/elapsed, 2), "errors": 0}, indent=2))
