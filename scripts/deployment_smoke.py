"""Exercise the public reverse proxy, event path and private monitoring on a running test stack."""
import base64
import json
import os
import time
import uuid
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request

from reservation_smoke import call, DATE, BASE, HTTP

def await_result(fn, timeout=90):
    end = time.monotonic() + timeout
    last = None
    while time.monotonic() < end:
        try:
            result = fn()
            if result:
                return result
        except (HTTPError, URLError, ConnectionError, TimeoutError, AssertionError) as error:
            last = error
        time.sleep(2)
    raise AssertionError(f"Timed out waiting for expected result: {last}")

def response(path, base=BASE, headers=None):
    with HTTP.open(Request(base+path, headers=headers or {}), timeout=10) as r:
        return r.status, r.headers, r.read()

def private_endpoint(path):
    try:
        response(path)
    except HTTPError as error:
        assert error.code == 404, (path, error.code)
    else:
        raise AssertionError(f"Public endpoint unexpectedly accessible: {path}")

def metric(query):
    _, _, body=response("/api/v1/query?"+urlencode({"query":query}), "http://127.0.0.1:9090")
    result=json.loads(body)
    assert result["status"]=="success"
    return result["data"]["result"]

def main():
    status, headers, body = await_result(lambda: response("/"))
    assert status==200 and b"<app-root" in body
    assert headers.get("X-Content-Type-Options")=="nosniff"
    for path in ("/actuator/health","/actuator/prometheus","/actuator/metrics","/swagger-ui/index.html","/v3/api-docs"):
        private_endpoint(path)

    password="DemoOnly-Passphrase-123!"
    email=f"deploy-{uuid.uuid4()}@example.test"
    token=call("/api/auth/register","POST",{"name":"Deployment Test","email":email,"password":password},expected=201)["token"]
    other=call("/api/auth/register","POST",{"name":"Other Test","email":f"other-{uuid.uuid4()}@example.test","password":password},expected=201)["token"]
    call("/api/notifications",expected=401)
    params={"trainNumber":"SR101","from":"SMVB","to":"TUP","date":DATE}
    req={**params,"quantity":1,"allowWaitlist":False,"requestId":str(uuid.uuid4())}
    booking=call("/api/bookings","POST",req,token)
    pnr=booking["pnr"]
    try:
        assert booking["status"]=="CONFIRMED"
        assert call("/api/bookings","POST",req,token)["pnr"]==pnr
        def find(kind):
            return next((n for n in call("/api/notifications",token=token) if n["pnr"]==pnr and n["type"]==kind),None)
        notice=await_result(lambda:find("BOOKING_CONFIRMED"))
        assert not notice["read"]
        call("/api/notifications/"+notice["eventId"]+"/read","POST",{},other,404)
        assert call("/api/notifications/"+notice["eventId"]+"/read","POST",{},token)["read"]
    finally:
        assert call("/api/bookings/"+pnr+"/cancel","POST",{},token)["status"]=="CANCELLED"
    await_result(lambda:find("BOOKING_CANCELLED"))
    assert len([n for n in call("/api/notifications",token=token) if n["pnr"]==pnr])==2
    assert call("/api/notifications",token=other)==[]
    print("Public web, authentication, outbox delivery, notification ownership and cancellation passed.")

    await_result(lambda: any(float(v["value"][1])==1 for v in metric('up{job="swarail-api"}')))
    for query in ("swarail_outbox_pending","swarail_outbox_oldest_age_seconds","http_server_requests_seconds_count",
                  "swarail_outbox_publish_total","swarail_notification_consume_total"):
        await_result(lambda: metric(query))
    await_result(lambda: any(float(v["value"][1])==0 for v in metric("swarail_outbox_pending")))
    grafana="http://127.0.0.1:3000"
    await_result(lambda: json.loads(response("/api/health",grafana)[2])["database"]=="ok")
    credentials=base64.b64encode(("admin:"+os.environ["SWARAIL_GRAFANA_PASSWORD"]).encode()).decode()
    data=await_result(lambda: json.loads(response("/api/dashboards/uid/swarail-ops",grafana,{"Authorization":"Basic "+credentials})[2]))
    assert len(data["dashboard"]["panels"])==10
    print("Prometheus scrape, pending outbox gauge and Grafana dashboard passed.")

if __name__=="__main__":
    main()
