"""Static check of mixins against the 26.3 client jar: shadows, accessors, injector methods and INVOKE/FIELD targets."""
import os, re, sys, subprocess, json, functools, collections
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
ROOT = REPO + "/src/main"
JAR = os.path.expanduser("~/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar")
JAVAP = os.path.expanduser("~/.gradle/jdks/eclipse_adoptium-25-amd64-windows.2/bin/javap.exe")
CACHE = REPO + "/tools/javap-cache.json"
cache = json.load(open(CACHE)) if os.path.exists(CACHE) else {}

def javap(cls):
    if cls in cache: return cache[cls]
    r = subprocess.run([JAVAP, "-p", "-s", "-cp", JAR, cls], capture_output=True, text=True, encoding="utf-8", errors="replace")
    out = r.stdout if r.returncode == 0 else None
    info = None
    if out:
        members = []
        sup = []
        lines = out.splitlines()
        for i, l in enumerate(lines):
            m = re.match(r"\s*(?:public |protected |private |static |final |abstract |synchronized |native |default |volatile |transient )*(?:<[^>]*> )?([\w.$<>\[\], ?]+?) ?([\w$<>]+)\((.*)\)", l)
            if "descriptor:" in l and members:
                members[-1]["desc"] = l.split("descriptor:")[1].strip()
                continue
            fm = re.match(r"\s*(?:public |protected |private |static |final |volatile |transient )*([\w.$<>\[\], ?]+) ([\w$]+);$", l)
            if l.strip().startswith(("public", "protected", "private", "static", "final", "abstract", "synchronized", "default", "volatile", "transient")) or re.match(r"\s+[\w.$<>\[\]]+ [\w$]+[;(]", l):
                if "(" in l:
                    name = re.search(r"([\w$<>]+)\(", l).group(1)
                    if name.split(".")[-1] == cls.split(".")[-1].split("$")[-1] or name == cls: name = "<init>"
                    members.append({"kind": "m", "name": name.split(".")[-1]})
                elif fm:
                    members.append({"kind": "f", "name": fm.group(2)})
            hm = re.match(r".*(?:class|interface|enum|record) [\w.$]+(?:<.*?>)? (?:extends ([\w.$<>, ?]+?))?(?: implements ([\w.$<>, ?]+))? ?\{", l)
            if hm and not sup:
                for g in (hm.group(1), hm.group(2)):
                    if g:
                        depth = 0; cur = ""
                        for ch in g:
                            if ch == "<": depth += 1
                            elif ch == ">": depth -= 1
                            elif ch == "," and depth == 0:
                                sup.append(cur.strip()); cur = ""; continue
                            if depth == 0 and ch not in "<>": cur += ch
                        if cur.strip(): sup.append(cur.strip())
        info = {"members": members, "super": [re.sub(r"<.*", "", s) for s in sup]}
    cache[cls] = info
    return info

def all_members(cls, seen=None):
    seen = seen or set()
    if cls in seen: return []
    seen.add(cls)
    info = javap(cls)
    if not info: return []
    res = list(info["members"])
    for s in info["super"]:
        if s.startswith("java.") : continue
        res += all_members(s, seen)
    return res

def has_method(cls, name, desc=None):
    for m in all_members(cls):
        if m["kind"] == "m" and m["name"] == name and (desc is None or m.get("desc") == desc):
            return True
    return False

def has_field(cls, name):
    return any(m["kind"] == "f" and m["name"] == name for m in all_members(cls))

def java_files():
    for d, _, fs in os.walk(ROOT + "/java"):
        for f in fs:
            if f.endswith(".java"): yield os.path.join(d, f)

problems = []
for f in java_files():
    s = open(f, encoding="utf-8").read()
    mm = re.search(r"@Mixin\(\s*(?:value\s*=\s*)?\{?\s*([\w.$]+)\.class", s)
    if not mm: continue
    imports = {i.split(".")[-1]: i for i in re.findall(r"^import ([\w.]+);", s, re.M)}
    simple = mm.group(1)
    head = simple.split(".")[0]
    target = imports.get(head, None)
    if target is None:
        continue
    target = target + ("$" + "$".join(simple.split(".")[1:]) if "." in simple else "")
    if not target.startswith("net.minecraft") and not target.startswith("com.mojang"):
        continue
    if not javap(target):
        problems.append((f, "target class missing: " + target)); continue
    short = os.path.basename(f)
    # shadows
    for m in re.finditer(r"@Shadow(?:\s*@\w+(?:\([^)]*\))?)*\s+(?:(?:public|protected|private|static|final|abstract)\s+)*(?:<[^>]+>\s*)?([\w.<>\[\], ?$]+?)\s+(\w+)\s*([;(=])", s):
        name, kind = m.group(2), m.group(3)
        if kind == "(":
            if not has_method(target, name): problems.append((short, f"@Shadow method {name} not in {target}"))
        else:
            if not has_field(target, name): problems.append((short, f"@Shadow field {name} not in {target}"))
    for m in re.finditer(r"@Accessor\(\s*\"(\w+)\"", s):
        if not has_field(target, m.group(1)): problems.append((short, f"@Accessor {m.group(1)} not in {target}"))
    for m in re.finditer(r"@Invoker\(\s*\"([\w<>]+)\"", s):
        if not has_method(target, m.group(1)): problems.append((short, f"@Invoker {m.group(1)} not in {target}"))
    # injectors
    for m in re.finditer(r"@(Inject|WrapOperation|ModifyArg|ModifyArgs|ModifyVariable|ModifyReturnValue|ModifyExpressionValue|Redirect|WrapWithCondition|ModifyConstant)\s*\((.*?)\)\s*\n\s*(?:public |private |protected )?(?:static )?(?:<[^>]+> )?[\w<>\[\],. ?]+ \w+\(", s, re.S):
        body = m.group(2)
        meths = re.findall(r"method\s*=\s*\{?\s*((?:\"[^\"]+\"\s*,?\s*)+)\}?", body)
        names = re.findall(r"\"([^\"]+)\"", meths[0]) if meths else []
        for n in names:
            nm = re.match(r"([\w<>$]+)(\(.*)?", n)
            nname, ndesc = nm.group(1), nm.group(2)
            if nname.startswith("lambda$") or nname.startswith("method_"):
                continue
            if not has_method(target, nname, ndesc):
                problems.append((short, f"@{m.group(1)} method {n} not in {target}"))
        for t in re.findall(r"target\s*=\s*\"(L[\w/$]+;[\w<>$]+(?:\(.*?\)\S+|:\S+))\"", body):
            tm = re.match(r"L([\w/$]+);([\w<>$]+)(.*)", t)
            owner, tname, tdesc = tm.group(1).replace("/", "."), tm.group(2), tm.group(3)
            if not (owner.startswith("net.minecraft") or owner.startswith("com.mojang")):
                continue
            if tdesc.startswith(":"):
                if not has_field(owner, tname): problems.append((short, f"target field {owner}.{tname} missing"))
            elif not has_method(owner, tname, tdesc):
                problems.append((short, f"target {owner}.{tname}{tdesc} missing"))
        for t in re.findall(r"value\s*=\s*\"NEW\"\s*,\s*target\s*=\s*\"([\w/$]+)\"", body):
            if not javap(t.replace("/", ".")): problems.append((short, f"NEW target {t} missing"))
json.dump(cache, open(CACHE, "w"))
for f, p in sorted(set(problems)):
    print(f"{os.path.basename(f)}: {p}")
print(len(set(problems)), "problems")

# --- handler signature check for @Inject: parameters must match the target method's
PRIM = {"Z": "boolean", "B": "byte", "C": "char", "S": "short", "I": "int", "J": "long", "F": "float", "D": "double"}
def desc_params(desc):
    out = []; i = 1
    while desc[i] != ")":
        arr = 0
        while desc[i] == "[": arr += 1; i += 1
        if desc[i] == "L":
            j = desc.index(";", i); t = desc[i+1:j].split("/")[-1].split("$")[-1]; i = j + 1
        else:
            t = PRIM[desc[i]]; i += 1
        out.append(t + "[]" * arr)
    return out

def java_params(sig):
    depth = 0; cur = ""; parts = []
    for ch in sig:
        if ch in "<(": depth += 1
        if ch in ">)": depth -= 1
        if ch == "," and depth == 0: parts.append(cur.strip()); cur = ""; continue
        cur += ch
    if cur.strip(): parts.append(cur.strip())
    res = []
    for p in parts:
        if "@Local" in p or "@Share" in p: continue
        p = re.sub(r"@\w+(\([^)]*\))?\s*", "", p).replace("final ", "").strip()
        t = p.rsplit(" ", 1)[0].strip()
        t = re.sub(r"<.*>", "", t).split(".")[-1]
        if t in ("CallbackInfo", "CallbackInfoReturnable"): break
        res.append(t)
    return res

sig_problems = []
for f in java_files():
    s = open(f, encoding="utf-8").read()
    mm = re.search(r"@Mixin\(\s*(?:value\s*=\s*)?\{?\s*([\w.$]+)\.class", s)
    if not mm: continue
    imports = {i.split(".")[-1]: i for i in re.findall(r"^import ([\w.]+);", s, re.M)}
    simple = mm.group(1); head = simple.split(".")[0]
    target = imports.get(head)
    if not target: continue
    target = target + ("$" + "$".join(simple.split(".")[1:]) if "." in simple else "")
    info = javap(target)
    if not info: continue
    for m in re.finditer(r"@Inject\s*\((.*?)\)\s*\n\s*(?:public |private |protected )?(?:static )?(?:<[^>]+> )?void (\w+)\((.*?)\)\s*\{", s, re.S):
        body, hname, params = m.group(1), m.group(2), m.group(3)
        meths = re.findall(r"method\s*=\s*\{?\s*((?:\"[^\"]+\"\s*,?\s*)+)\}?", body)
        names = re.findall(r"\"([^\"]+)\"", meths[0]) if meths else []
        if "locals" in body: continue
        for n in names:
            nm = re.match(r"([\w<>$]+)(\(.*)?", n)
            cands = [x for x in all_members(target) if x["kind"] == "m" and x["name"] == nm.group(1) and x.get("desc") and (nm.group(2) is None or x["desc"] == nm.group(2))]
            if len(cands) != 1: continue
            want = desc_params(cands[0]["desc"])
            have = java_params(params)
            if [w.split("[")[0] for w in want] != [h.split("[")[0] for h in have] and not (len(want) == len(have) and all(h in ("S", "T", "M", "E", "Object") or h == w for w, h in zip(want, have))):
                sig_problems.append(f"{os.path.basename(f)}: {hname} -> {n}: want {want} have {have}")
for p in sig_problems: print("SIG", p)
print(len(sig_problems), "signature problems")
