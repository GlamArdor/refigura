# usage: ferr.py <FileName> : prints unique errors for that file with symbol/location lines
import sys
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
L=open(REPO + "/build.log",encoding="utf-8",errors="replace").read().split("\n")
seen=set(); out=[]
for i,l in enumerate(L):
    if ": error:" in l and ("\\"+sys.argv[1]+".java") in l:
        key=l.strip()
        if key in seen: continue
        seen.add(key)
        blk=[key.split("figura\\")[-1]]
        for k in range(i+1,min(i+6,len(L))):
            if ": error:" in L[k] or "warning:" in L[k]: break
            t=L[k].rstrip()
            if t.strip().startswith("^"): continue
            blk.append("   "+t.strip()[:220])
        out.append("\n".join(blk))
print("\n".join(out))
