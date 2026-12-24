import re,collections,sys
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
L=open(REPO + "/build.log",encoding="utf-8",errors="replace").read().split("\n")
L=list(dict.fromkeys(l.strip() for l in L if ": error:" in l))
c=collections.Counter()
for l in L:
    f=l.split(".java:")[0].replace("\\","/").split("/")[-1]
    c[f]+=1
print(sum(c.values())); print(c.most_common(int(sys.argv[1]) if len(sys.argv)>1 else 300))
