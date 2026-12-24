import re, pathlib
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
root = pathlib.Path(REPO + "/src/main/java")
pat = re.compile(r'@ExpectPlatform\s*\n(\s*)(public|private|protected)?\s*static\s+(<[^>]+>\s+)?([\w<>\[\], ?.]+?)\s+(\w+)\(([^)]*)\)\s*(throws [\w, .]+)?\s*\{[^{}]*\}', re.M)
for f in root.rglob("*.java"):
    s = f.read_text(encoding="utf-8")
    if "@ExpectPlatform" not in s: continue
    pkg = re.search(r'^package ([\w.]+);', s, re.M).group(1)
    cls = f.stem
    impl = f"{pkg}.fabric.{cls}Impl"
    def rep(m):
        ind, vis, gen, ret, name, params, thr = m.groups()
        args = ", ".join(p.strip().split()[-1] for p in params.split(",") if p.strip())
        call = f"{impl}.{name}({args});"
        body = call if ret.strip() == "void" else "return " + call
        return f"{ind}{vis+' ' if vis else ''}static {gen or ''}{ret} {name}({params}) {thr+' ' if thr else ''}{{\n{ind}    {body}\n{ind}}}"
    s2 = pat.sub(rep, s)
    s2 = re.sub(r'import dev\.architectury\.injectables\.annotations\.ExpectPlatform;\n', '', s2)
    left = s2.count("@ExpectPlatform")
    f.write_text(s2, encoding="utf-8")
    print(f.name, "left", left)
