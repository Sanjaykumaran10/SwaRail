"""Isolated-lab checks for multi-replica traffic, booking races and worker recovery."""
import argparse
import collections
import concurrent.futures
import json
import math
import os
import pathlib
import time
import uuid
from urllib.parse import urlencode
from urllib.request import Request
from reservation_smoke import call, DATE, BASE, HTTP
from deployment_smoke import await_result, metric

PASSWORD="Disposable-lab-Only-123!"

def register():
    return call("/api/auth/register","POST",{
        "name":"Distributed Lab","email":f"lab-{uuid.uuid4()}@example.test","password":PASSWORD
    },expected=201)["token"]

def booking_request(train):
    return {"trainNumber":train,"from":"SMVB","to":"TUP","date":DATE,
            "quantity":1,"allowWaitlist":True,"requestId":str(uuid.uuid4())}

def raw(path, body=None, token=None):
    headers={"Content-Type":"application/json"}
    if token:
        headers["Authorization"]="Bearer "+token
    request=Request(BASE+path,data=None if body is None else json.dumps(body).encode(),headers=headers,
                    method="GET" if body is None else "POST")
    start=time.perf_counter()
    with HTTP.open(request,timeout=30) as response:
        return json.load(response),response.headers.get("X-SwaRail-Lab-Instance"),(time.perf_counter()-start)*1000

def traffic(replicas, label):
    path="/api/trains/search?"+urlencode({"from":"SMVB","to":"TUP","date":DATE})
    def warm():
        values=[raw(path) for _ in range(20)]
        return values[0][0] if len({v[1] for v in values if v[1]})==replicas else None
    expected=await_result(warm,timeout=90)
    with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
        start=time.perf_counter()
        rows=list(pool.map(lambda _:raw(path),range(200)))
        elapsed=time.perf_counter()-start
    assert all(data==expected for data,_,_ in rows), "Search results differed across replicas."
    counts=collections.Counter(instance for _,instance,_ in rows)
    assert None not in counts and len(counts)==replicas, counts
    latency=sorted(ms for _,_,ms in rows)
    print("SWARAIL_SCALE "+json.dumps({"label":label,"requests":200,"workers":12,
          "replicas":len(counts),"distribution":list(counts.values()),
          "p50_ms":round(latency[math.ceil(len(latency)*.5)-1],3),
          "p95_ms":round(latency[math.ceil(len(latency)*.95)-1],3),
          "requests_per_second":round(len(rows)/elapsed,2),"errors":0}),flush=True)

def outage(state):
    token=register()
    params={"trainNumber":"SR101","from":"SMVB","to":"TUP","date":DATE}
    before=call("/api/availability?"+urlencode(params))["availableSeats"]
    request=booking_request("SR101")
    booked=call("/api/bookings","POST",request,token)
    pnr=booked["pnr"]
    assert booked["status"]=="CONFIRMED"
    assert call("/api/bookings","POST",request,token)["pnr"]==pnr
    assert call("/api/bookings/"+pnr+"/cancel","POST",{},token)["status"]=="CANCELLED"
    assert call("/api/availability?"+urlencode(params))["availableSeats"]==before
    assert call("/api/notifications",token=token)==[], "Worker was not stopped."
    # Store the short-lived fictional test session outside the repository, mode 0600.
    fd=os.open(state,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,"w") as file:
        json.dump({"token":token,"pnr":pnr},file)
    print("SWARAIL_OUTAGE booking and cancellation succeeded without worker; no notification yet.",flush=True)

def recover(state):
    path=pathlib.Path(state)
    try:
        data=json.loads(path.read_text())
        token,pnr=data["token"],data["pnr"]
        def notifications():
            events=[n for n in call("/api/notifications",token=token) if n["pnr"]==pnr]
            return events if len(events)==2 else None
        events=await_result(notifications,timeout=120)
        assert {e["type"] for e in events}=={"BOOKING_CONFIRMED","BOOKING_CANCELLED"}
        assert len({e["eventId"] for e in events})==2
        assert call("/api/bookings/"+pnr,token=token)["status"]=="CANCELLED"
        print("SWARAIL_RECOVERY both durable events delivered once after worker restart.",flush=True)
    finally:
        path.unlink(missing_ok=True)

def race():
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        tokens=list(pool.map(lambda _:register(),range(20)))
    requests=[booking_request("LAB001") for _ in tokens]
    with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
        results=list(pool.map(lambda values:raw("/api/bookings",values[0],values[1]),zip(requests,tokens)))
    statuses=collections.Counter(data["status"] for data,_,_ in results)
    assert statuses=={"CONFIRMED":4,"WAITLISTED":16}, statuses
    replicas={replica for _,replica,_ in results}
    assert None not in replicas and len(replicas)>=2, replicas
    confirmed=[data for data,_,_ in results if data["status"]=="CONFIRMED"]
    assert len({seat for booking in confirmed for seat in booking["seatNumbers"]})==4
    assert len({data["pnr"] for data,_,_ in results})==20
    # Every committed request eventually produces exactly one matching notification.
    def all_notified():
        for (booking,_,_),token in zip(results,tokens):
            events=[n for n in call("/api/notifications",token=token) if n["pnr"]==booking["pnr"]]
            if not events:
                return False
            assert len(events)==1
            expected="BOOKING_CONFIRMED" if booking["status"]=="CONFIRMED" else "BOOKING_WAITLISTED"
            assert events[0]["type"]==expected
        return True
    await_result(all_notified,timeout=120)
    print("SWARAIL_RACE 20 requests across "+str(len(replicas))+
          " replicas; 4 distinct confirmed seats, 16 waitlisted, 20 unique notifications.",flush=True)

def targets():
    await_result(lambda:len([v for v in metric('up{job="swarail-api"}') if float(v["value"][1])==1])==2)
    print("SWARAIL_DISCOVERY Prometheus independently scrapes both API replicas.",flush=True)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("mode",choices=["traffic","outage","recover","race","targets"])
    p.add_argument("--replicas",type=int,default=2)
    p.add_argument("--label",default="scaled")
    p.add_argument("--state")
    args=p.parse_args()
    if args.mode in ("outage","recover") and not args.state:
        p.error("--state must be a private temporary file path")
    if args.mode=="traffic":
        traffic(args.replicas,args.label)
    elif args.mode=="outage":
        outage(args.state)
    elif args.mode=="recover":
        recover(args.state)
    elif args.mode=="race":
        race()
    else:
        targets()

if __name__=="__main__":
    main()
