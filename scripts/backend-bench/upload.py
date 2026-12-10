"""Times a staged artwork upload through the storefront API (begin upload, then PUT every part).

Usage: python3 scripts/backend-bench/upload.py <port> <purpose-json> <size-bytes> <runs>

`<purpose-json>` is how that backend's JSON encodes `UploadPurpose.Original`: `'"Original"'` (zio-schema /
jsoniter) or `'{"Original":{}}'` (kyo-schema). Keep `<runs>` at 5 or less: the dev server's upload throttle
answers 429 after that (per session and client address).
"""

import json
import sys
import time
import urllib.request

port, purpose, size, runs = int(sys.argv[1]), json.loads(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
base = f"http://127.0.0.1:{port}"


def request(method, path, data=None, headers=None):
    req = urllib.request.Request(base + path, data=data, method=method, headers=headers or {})
    with urllib.request.urlopen(req) as resp:
        return resp.read()


token = json.loads(request("POST", "/api/v1/storefront/session"))["session"]["token"]
auth = {"Authorization": "Bearer " + token}
# A PDF signature is enough for the content check; the rest is filler.
body = (b"%PDF-1.7\n" + b"x" * size)[: size - 7] + b"\n%%EOF\n"

timings = []
for _ in range(runs):
    started = time.time()
    begin = json.dumps({"purpose": purpose, "fileName": "big.pdf", "sizeBytes": len(body)}).encode()
    instruction = json.loads(
        request("POST", "/api/v1/storefront/uploads", begin, {**auth, "Content-Type": "application/json"})
    )
    part_size = instruction["partSize"]
    for number, offset in enumerate(range(0, len(body), part_size)):
        request(
            "PUT",
            instruction["url"] + str(number),
            body[offset : offset + part_size],
            {**auth, "Content-Type": "application/octet-stream"},
        )
    timings.append(time.time() - started)

best = min(timings)
print(
    f"size={size >> 20}MiB runs={runs} best={best:.3f}s median={sorted(timings)[len(timings) // 2]:.3f}s "
    f"MiB/s={(size / 2**20) / best:.0f}"
)
