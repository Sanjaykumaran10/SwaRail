"""Exercise reservations using fictional unique accounts on a running local demo."""
import json
import os
import uuid
from datetime import datetime, timedelta
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, ProxyHandler, build_opener
from zoneinfo import ZoneInfo

BASE = os.environ.get("SWARAIL_API_BASE", "http://localhost:8080")
HTTP = build_opener(ProxyHandler({}))
DATE = (datetime.now(ZoneInfo("Asia/Kolkata")).date() + timedelta(days=1)).isoformat()

def call(path, method="GET", body=None, token=None, expected=200):
    data = None if body is None else json.dumps(body).encode()
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    try:
        with HTTP.open(Request(BASE + path, data=data, method=method, headers=headers), timeout=20) as response:
            assert response.status == expected
            return json.load(response)
    except HTTPError as error:
        assert error.code == expected, f"{path}: expected {expected}, got {error.code}: {error.read().decode()}"
        return None

def main():
    password = "DemoOnly-Passphrase-123!"
    email = f"smoke-{uuid.uuid4()}@example.test"
    token = call("/api/auth/register", "POST", {"name":"Smoke Test", "email":email,"password":password}, expected=201)["token"]
    call("/api/auth/login", "POST", {"email":email,"password":"wrong"}, expected=401)
    token = call("/api/auth/login", "POST", {"email":email,"password":password})["token"]
    other = call("/api/auth/register", "POST", {"name":"Other Test", "email":f"other-{uuid.uuid4()}@example.test", "password":password}, expected=201)["token"]
    params = {"trainNumber":"SR101","from":"SMVB","to":"TUP","date":DATE}
    path = "/api/availability?" + urlencode(params)
    available = call(path)["availableSeats"]
    assert available >= 2, "Choose a fresh demo database or a different date."
    call("/api/bookings", expected=401)
    body = {**params,"quantity":2,"allowWaitlist":False,"requestId":str(uuid.uuid4())}
    booking = call("/api/bookings","POST",body,token)
    assert booking["status"] == "CONFIRMED" and len(booking["seatNumbers"]) == 2
    pnr = booking["pnr"]
    try:
        assert call("/api/bookings","POST",body,token)["pnr"] == pnr
        assert call(path)["availableSeats"] == available - 2
        assert len(call("/api/bookings",token=token)) == 1
        call("/api/bookings/"+pnr,token=other,expected=404)
        call("/api/bookings/"+pnr+"/cancel","POST",{},other,404)
    finally:
        assert call("/api/bookings/"+pnr+"/cancel","POST",{},token)["status"] == "CANCELLED"
    assert call(path)["availableSeats"] == available
    assert call("/api/bookings/"+pnr+"/cancel","POST",{},token)["status"] == "CANCELLED"
    print("Reservation smoke test passed: auth, booking, retry, ownership, cancellation and seat restoration.")

if __name__ == "__main__":
    main()
