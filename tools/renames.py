"""Builds the Mojang 1.21.8 -> Mojang 26.3 rename table through intermediary and applies it to sources.

usage: renames.py apply <java dir>      rewrites class names (and unanimous member renames) in place
       renames.py report <java dir>     lists member names used in the sources that changed
       renames.py cls <name>            shows where a 1.21.8 class went
"""
import os, re, sys, zipfile, pickle

HOME = os.path.expanduser("~")
OLD = HOME + "/.gradle/caches/fabric-loom/1.21.11/layered/loom.mappings-layered+hash.2198.jar"
NEW = HOME + "/.gradle/caches/fabric-loom/26.3/intermediary-v2-b1dccd5fcf9a7829a8179ebe105d414371a0c505.tiny"
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
CACHE = REPO + "/tools/renames-12111.pickle"


def parse(lines, src_col, dst_col):
    """Returns classes {inter: name}, members {(inter_cls, kind, inter): name}"""
    classes, members = {}, {}
    cur = None
    for line in lines:
        p = line.rstrip("\n").split("\t")
        if p[0] == "c":
            cur = p[1 + src_col]
            classes[cur] = p[1 + dst_col]
        elif len(p) > 2 and p[0] == "" and p[1] in ("m", "f"):
            # \t m desc n0 n1 n2
            names = p[3:]
            members[(cur, p[1], names[src_col])] = names[dst_col]
    return classes, members


def load():
    if os.path.exists(CACHE):
        return pickle.load(open(CACHE, "rb"))
    with zipfile.ZipFile(OLD) as z:
        old_lines = z.read("mappings/mappings.tiny").decode().splitlines()[1:]
    # layered: intermediary named official
    oc, om = parse(old_lines, 0, 1)
    new_lines = open(NEW, encoding="utf-8").read().splitlines()[1:]
    # 26.3: official intermediary -> key by intermediary
    nc, nm = parse(new_lines, 1, 0)
    cls = {}
    for inter, old in oc.items():
        new = nc.get(inter)
        cls[old] = new  # None = gone
    mem = {}  # (old_cls, kind, old_name) -> new_name or None
    for (icls, kind, iname), old in om.items():
        new = nm.get((icls, kind, iname))
        mem[(oc[icls], kind, old)] = new
    data = (cls, mem)
    pickle.dump(data, open(CACHE, "wb"))
    return data


def java_files(root):
    for d, _, fs in os.walk(root):
        for f in fs:
            if f.endswith(".java"):
                yield os.path.join(d, f)


def simple(n):
    return n.split("/")[-1].split("$")[-1]


SRC263 = REPO + "/../_port26/mc263-src"
HIER_CACHE = REPO + "/../_port26/hier.pickle"


def hierarchy():
    """26.3 class -> direct supertypes (26.3 names, slash form), from the decompiled sources."""
    if os.path.exists(HIER_CACHE):
        return pickle.load(open(HIER_CACHE, "rb"))
    sup = {}
    for f in java_files(SRC263):
        text = open(f, encoding="utf-8", errors="replace").read()
        pkg = re.search(r"^package ([\w.]+);", text, re.M)
        pkg = pkg.group(1).replace(".", "/") if pkg else ""
        imports = {i.split(".")[-1]: i.replace(".", "/") for i in re.findall(r"^import ([\w.]+);", text, re.M)}
        for m in re.finditer(r"(?:class|interface|record|enum) (\w+)(?:<[^{]*?>)?(?:\([^)]*\))?\s*((?:extends|implements)[^{]*)\{", text):
            name = m.group(1)
            outer = os.path.splitext(os.path.basename(f))[0]
            full = pkg + "/" + (outer if name == outer else outer + "$" + name)
            parents = []
            for t in re.findall(r"([A-Z]\w*)(?:\.(\w+))?(?:<[^,{]*?>)?", m.group(2)):
                base, inner = t
                p = imports.get(base, pkg + "/" + base)
                if inner:
                    p += "$" + inner
                parents.append(p)
            sup[full] = parents
    pickle.dump(sup, open(HIER_CACHE, "wb"))
    return sup


def apply(root):
    cls, mem = load()
    rev = {v: k for k, v in cls.items() if v}
    sup = hierarchy()
    members_of = {}
    for (c, kind, old), new in mem.items():
        if old.startswith("<") or old.startswith("lambda$") or old.startswith("access$"):
            continue
        members_of.setdefault(c, []).append((kind, old, new))

    def supers(old_cls, seen):
        if old_cls in seen:
            return
        seen.add(old_cls)
        new = cls.get(old_cls)
        for p in sup.get(new, []) if new else []:
            o = rev.get(p)
            if o:
                supers(o, seen)

    full = {}
    simp = {}
    for old, new in cls.items():
        if new and old != new:
            full[old.replace("/", ".").replace("$", ".")] = new.replace("/", ".").replace("$", ".")
            so, sn = simple(old), simple(new)
            if so != sn and so.isidentifier() and not so[0].isdigit():
                simp.setdefault(so, set()).add(sn)
    dotted = {old.replace("/", ".").replace("$", "."): old for old in cls}
    changed = 0
    for f in java_files(root):
        src = open(f, encoding="utf-8").read()
        orig = src
        scope = set()
        for imp in re.findall(r"^import (?:static )?([\w.]+?)(?:\.\*)?;", src, re.M):
            o = dotted.get(imp)
            if o:
                supers(o, scope)
                # nested classes of an imported class are in scope too
                for d, oo in dotted.items():
                    if d.startswith(imp + "."):
                        supers(oo, scope)
        meth, fld = {}, {}
        for c in scope:
            for kind, old, new in members_of.get(c, []):
                (meth if kind == "m" else fld).setdefault(old, set()).add(new)
        for table, pat in ((meth, r"(?<![\w$])%s(?=\s*\()|(?<=::)%s(?![\w$])"), (fld, r"(?<=\.)%s(?![\w$(])")):
            for old, news in table.items():
                live = {n for n in news if n}
                if len(live) != 1 or None in news:
                    continue
                n = next(iter(live))
                if n == old:
                    continue
                p = pat.replace("%s", re.escape(old))
                src2 = re.sub(p, n, src)
                if src2 != src:
                    print("  ", os.path.basename(f), old, "->", n)
                src = src2
        for o in sorted(full, key=len, reverse=True):
            src = re.sub(r"(?<![\w.])" + re.escape(o) + r"(?![\w])", full[o], src)
        for o, ns in simp.items():
            if len(ns) == 1:
                src = re.sub(r"(?<![\w.$])" + re.escape(o) + r"(?![\w])", next(iter(ns)), src)
        if src != orig:
            open(f, "w", encoding="utf-8").write(src)
            changed += 1
    print("files changed:", changed)


def report(root):
    cls, mem = load()
    text = "\n".join(open(f, encoding="utf-8").read() for f in java_files(root))
    used = set(re.findall(r"[.:](\w+)\s*\(", text)) | set(re.findall(r"\.(\w+)\b", text))
    for (c, kind, old), new in sorted(mem.items()):
        if old in used and new != old and not old.startswith("<"):
            print(f"{kind} {c.split('/')[-1]}.{old} -> {new}")


def cls_cmd(name):
    cls, mem = load()
    for old, new in cls.items():
        if old.endswith("/" + name) or old.endswith("$" + name) or old == name:
            print(old, "->", new)


if __name__ == "__main__":
    {"apply": apply, "report": report, "cls": cls_cmd}[sys.argv[1]](sys.argv[2])
