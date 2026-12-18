"""Exercise the restricted public configuration in CI."""
from urllib.request import urlopen, Request
from urllib.error import HTTPError, URLError
from time import sleep
import json
import uuid

base = "http://127.0.0.1:4819"
for i in range(90):
    try:
        if json.load(urlopen(base+"/api/overview", timeout=3))["showcase"]:
            break
    except (URLError, ConnectionError, TimeoutError):
        pass
    sleep(1)
else:
    raise RuntimeError("Showcase did not start")

def post(path, data, key):
    req = Request(base+path, json.dumps(data).encode(), {
        "Content-Type":"application/json", "Idempotency-Key":key
    })
    try:
        with urlopen(req) as r:
            return r.status, r.read()
    except HTTPError as error:
        return error.code, None

key = str(uuid.uuid4())
task = dict(input="Hello from QueueForge", kind="FLAKY", maxAttempts=2)
status, raw = post("/api/jobs",task,key)
assert status == 200
assert post("/api/jobs",task,key) == (status,raw)
assert post("/api/jobs",dict(task,input="private"),"other")[0] == 400
assert post("/api/schedules",dict(task=task,cron="0 * * * * *"),key)[0] == 403
for _ in range(25):
    jobs = json.load(urlopen(base+"/api/overview"))["jobs"]
    if any(j["id"] == json.loads(raw)["id"] and j["state"] == "SUCCEEDED" and j["attempts"] == 2 for j in jobs):
        break
    sleep(1)
else:
    raise RuntimeError("Retry did not finish")
print("Public job processing and restrictions passed")
