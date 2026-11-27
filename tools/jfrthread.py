# usage: python tools/jfrthread.py <thread name prefix> [filter frame]: self and inclusive time of one thread's samples
# from build/samples.txt (jfr print --events jdk.ExecutionSample <file> > build/samples.txt)
import re, collections, sys
want = sys.argv[1]
must = sys.argv[2] if len(sys.argv) > 2 else None
txt = open(__import__("os").path.join(__import__("os").path.dirname(__file__), "..", "build", "samples.txt"), encoding="utf-8", errors="replace").read()
selfc = collections.Counter(); incl = collections.Counter(); n = 0
for e in txt.split("jdk.ExecutionSample {")[1:]:
    m = re.search(r'sampledThread = "([^"]*)"', e)
    if not m or not m.group(1).startswith(want): continue
    frames = re.findall(r"^\s+([\w.$<>/]+)\(.*?\)\s+line:", e, re.M)
    if not frames or (must and not any(must in f for f in frames)): continue
    n += 1
    selfc[frames[0]] += 1
    for f in set(frames): incl[f] += 1
print("samples:", n)
print("--- self top 25")
for k, v in selfc.most_common(25): print(f"{v*100/n:5.1f}% {k}")
print("--- inclusive figura top 40")
for k, v in [x for x in incl.most_common(6000) if "figura" in x[0].lower()][:40]: print(f"{v*100/n:5.1f}% {k}")
