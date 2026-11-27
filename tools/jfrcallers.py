# usage: python tools/jfrcallers.py <thread prefix> <frame substring> [depth]: the callers of a frame (outermost occurrence) by sample count
import re, collections, sys, os
want, frame = sys.argv[1], sys.argv[2]
depth = int(sys.argv[3]) if len(sys.argv) > 3 else 6
txt = open(os.path.join(os.path.dirname(__file__), "..", "build", "samples.txt"), encoding="utf-8", errors="replace").read()
c = collections.Counter(); n = 0; hit = 0
for e in txt.split("jdk.ExecutionSample {")[1:]:
    m = re.search(r'sampledThread = "([^"]*)"', e)
    if not m or not m.group(1).startswith(want): continue
    n += 1
    fr = re.findall(r"^\s+([\w.$<>/]+)\(.*?\)\s+line:\s*(\d+)", e, re.M)
    idx = [i for i, (f, l) in enumerate(fr) if frame in f]
    if not idx: continue
    hit += 1
    i = max(idx)
    c[" < ".join(f.split(".")[-2] + "." + f.split(".")[-1] + ":" + l for f, l in fr[i + 1:i + 1 + depth])] += 1
print(f"{hit} of {n} samples ({hit * 100 / max(n, 1):.1f}%)")
for k, v in c.most_common(12): print(f"{v * 100 / n:5.1f}% {k}")
