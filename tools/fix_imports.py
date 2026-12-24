"""Rewrites imports of classes that moved package in 26.3 (unique simple-name match)."""
import os, re, sys, collections
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
SRC = REPO + "/../_port26/mc263-src"
classes = set()
for d, _, fs in os.walk(SRC):
    for f in fs:
        if f.endswith(".java"):
            rel = os.path.relpath(os.path.join(d, f), SRC)[:-5].replace(os.sep, ".")
            classes.add(rel)
by_simple = collections.defaultdict(list)
for c in classes:
    by_simple[c.split(".")[-1]].append(c)
root = sys.argv[1]
fixed = collections.Counter(); unresolved = collections.Counter()
for d, _, fs in os.walk(root):
    for f in fs:
        if not f.endswith(".java"): continue
        p = os.path.join(d, f); s = open(p, encoding="utf-8").read(); o = s
        def rep(m):
            imp = m.group(2)
            if not (imp.startswith("net.minecraft.") or imp.startswith("com.mojang.")): return m.group(0)
            parts = imp.split(".")
            # find outer class: longest prefix that is a class
            for i in range(len(parts), 1, -1):
                outer = ".".join(parts[:i])
                if outer in classes:
                    return m.group(0)
            # try resolving the first capitalized segment
            idx = next((i for i, x in enumerate(parts) if x[:1].isupper()), len(parts) - 1)
            simple = parts[idx]; rest = parts[idx + 1:]
            cands = by_simple.get(simple, [])
            if len(cands) == 1:
                new = ".".join([cands[0]] + rest)
                fixed[imp + " -> " + new] += 1
                return m.group(1) + new + ";"
            unresolved[imp + (" ?" + ",".join(cands) if cands else "")] += 1
            return m.group(0)
        s = re.sub(r"^(import (?:static )?)([\w.]+);", rep, s, flags=re.M)
        if s != o: open(p, "w", encoding="utf-8").write(s)
for k, v in sorted(fixed.items()): print("FIX", k)
for k, v in sorted(unresolved.items()): print("UNRES", v, k)
