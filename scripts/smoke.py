"""Run against a local QueueForge stack with at least one worker."""
import json
import os
import time
import uuid
from urllib.request import Request, urlopen
from urllib.error import URLError, HTTPError

base = os.getenv("BASE_URL", "http://127.0.0.1:8080")


def call(path, body=None, key=None, method=None):
    headers = {"Content-Type": "application/json"}
    if key:
        headers["Idempotency-Key"] = key
    data = json.dumps(body).encode() if body is not None else None
    with urlopen(Request(base + path, data, headers, method=method), timeout=5) as response:
        raw = response.read()
        return json.loads(raw) if raw else None


def wait_for(check):
    for _ in range(90):
        if check():
            return
        time.sleep(1)
    raise TimeoutError("Expected queue state was not reached")


def ready():
    try:
        return bool(call("/api/overview")["workers"])
    except (URLError, TimeoutError, ConnectionError):
        return False


wait_for(ready)
assert b"QueueForge" in urlopen(base + "/").read()
assert b"guide.html" in urlopen(base + "/").read()
assert b"Follow a job" in urlopen(base + "/guide.html").read()
key = str(uuid.uuid4())
task = dict(kind="FLAKY", input="hello", priority=5, maxAttempts=2)
job = call("/api/jobs", task, key)
assert call("/api/jobs", task, key) == job
try:
    call("/api/jobs", dict(task, input="different"), key)
    raise AssertionError("Conflicting request was accepted")
except HTTPError as error:
    assert error.code == 409

path = "/api/jobs/" + job["id"]
wait_for(lambda: call(path)["state"] == "SUCCEEDED")
assert call(path)["attempts"] == 2
dead = call("/api/jobs", dict(task, kind="FAIL", maxAttempts=1), key + "-dead")
path = "/api/jobs/" + dead["id"]
wait_for(lambda: call(path)["state"] == "DEAD")
first = call(path)
assert first["attempts"] == 1
with urlopen(Request(base + path + "/retry", method="POST"), timeout=5) as response:
    assert response.status == 200


def failed_again():
    # Every run that ends sets finished_at, so a new value means that the job ran again.
    job = call(path)
    return job["state"] == "DEAD" and job["finished_at"] != first["finished_at"]


wait_for(failed_again)
assert call(path)["attempts"] == 1
schedule = call("/api/schedules", dict(cron="0 * * * * *", task=task))
call("/api/schedules/" + schedule["id"], method="DELETE")
print("Dashboard, workers, idempotency, retries, dead letters and schedules passed.")
