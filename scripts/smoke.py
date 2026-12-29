"""Run against a started SwaRail development stack. No external dependencies."""
import json
import os
from datetime import datetime, timedelta
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import ProxyHandler, build_opener
from zoneinfo import ZoneInfo

BASE = os.environ.get("SWARAIL_API_BASE", "http://localhost:8080")
HTTP = build_opener(ProxyHandler({}))
DATE = (datetime.now(ZoneInfo("Asia/Kolkata")).date() + timedelta(days=1)).isoformat()

def get(path, expected=200):
    try:
        with HTTP.open(BASE + path, timeout=10) as response:
            assert response.status == expected
            return json.load(response)
    except HTTPError as error:
        assert error.code == expected, f"{path}: expected {expected}, got {error.code}"
        return json.load(error)

def search(origin, destination, date=DATE, expected=200):
    return get("/api/trains/search?" + urlencode({"from": origin, "to": destination, "date": date}), expected)

def main():
    if os.environ.get("SWARAIL_SKIP_MANAGEMENT") != "true":
        assert get("/actuator/health")["status"] == "UP"
    assert len(get("/api/stations")) == 12
    results = search("SMVB", "TUP")
    assert [train["number"] for train in results] == ["SR101", "SR103", "SR105"]
    assert results[-1]["durationMinutes"] == 360
    assert results[-1]["departure"].startswith(DATE + "T22:00")
    assert results[-1]["arrival"].startswith((datetime.fromisoformat(DATE) + timedelta(days=1)).date().isoformat() + "T04:00")
    day_two = next(train for train in search("JTJ", "TUP") if train["number"] == "SR105")
    assert day_two["departure"].startswith(DATE + "T00:23")
    assert day_two["serviceDate"] == (datetime.fromisoformat(DATE) - timedelta(days=1)).date().isoformat()
    assert [train["number"] for train in search("TUP", "SMVB")] == ["SR102"]
    assert search("MAS", "TUP") == []
    assert len(get("/api/trains/SR101/stops")) == 8
    get("/api/trains/UNKNOWN/stops", 404)
    search("SMVB", "SMVB", expected=400)
    search("SMVB", "NO", expected=400)
    search("SMVB", "TUP", "2000-01-01", 400)
    get("/api/trains/search?from=SMVB&to=TUP", 400)
    get("/api/trains/search?from=SMVB&to=TUP&date=invalid", 400)
    print("All API smoke assertions passed.")

if __name__ == "__main__":
    main()
