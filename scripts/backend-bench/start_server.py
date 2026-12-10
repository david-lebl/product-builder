"""Starts a backend's in-memory dev server and reports how long it took to answer `/healthz`.

Usage: python3 scripts/backend-bench/start_server.py <launcher> <port> <workdir> <logfile>

`<launcher>` is the script `./mill show apps.server.dev.launcher` prints (run from that branch's checkout).
Prints `<seconds> <pid>`; the server keeps running (stop it with `kill <pid>`). `<pid>` is the JVM's, so
`ps -o rss= -p <pid>` gives its resident memory in KiB.
"""

import os
import subprocess
import sys
import time
import urllib.request

launcher, port, workdir, log = sys.argv[1:5]
os.makedirs(workdir, exist_ok=True)
env = dict(os.environ, PORT=port, COMPANY_REGISTRY="sample")  # sample registry: no ARES network calls

start = time.time()
server = subprocess.Popen(["sh", launcher], cwd=workdir, env=env, stdout=open(log, "w"), stderr=subprocess.STDOUT)
while True:
    try:
        urllib.request.urlopen(f"http://localhost:{port}/healthz", timeout=1).read()
        break
    except Exception:
        time.sleep(0.02)
    if time.time() - start > 120:
        server.kill()
        sys.exit("the server did not answer /healthz within 120 s")
print(round(time.time() - start, 2), server.pid)
