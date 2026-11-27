# usage: python tools/jfrlua.py [thread prefix] [depth]: worker samples of build/samples.txt by compiled Lua function
# (the generated class nearest the leaf, so Java called from it counts to it), grouped by library file and by function
import re, collections, sys, os
want = sys.argv[1] if len(sys.argv) > 1 else "Figura Avatar"
txt = open(os.path.join(os.path.dirname(__file__), "..", "build", "samples.txt"), encoding="utf-8", errors="replace").read()
JAVA = ("org.", "java.", "jdk.", "sun.", "com.", "net.", "it.", "io.", "kotlin.")
n = 0; lua = 0
byfile = collections.Counter(); byfn = collections.Counter(); outer = collections.Counter()
for e in txt.split("jdk.ExecutionSample {")[1:]:
    m = re.search(r'sampledThread = "([^"]*)"', e)
    if not m or not m.group(1).startswith(want): continue
    n += 1
    fr = re.findall(r"^\s+([\w.$<>/]+)\(.*?\)\s+line:\s*(\d+)", e, re.M)
    gen = [(f, l) for f, l in fr if not f.startswith(JAVA)]
    if not gen: continue
    lua += 1
    f, l = gen[0]
    cls = f.rsplit(".", 1)[0]
    lib = re.sub(r"^(Scripts_Library_|Scripts_|libs_|lib_|scripts_|Libs_|library_)", "", cls.split("$")[0])
    byfile[lib] += 1
    byfn[cls + ":" + l] += 1
    # the outermost generated frame: the event or part function that started it
    o = gen[-1][0].rsplit(".", 1)[0]
    outer[re.sub(r"^(Scripts_Library_|Scripts_|libs_|lib_|scripts_)", "", o)] += 1
print(f"samples {n}, in compiled Lua {lua} ({lua * 100 / max(n, 1):.1f}%)")
print("--- by library file (leaf Lua frame)")
for k, v in byfile.most_common(30): print(f"{v * 100 / n:5.1f}% {k}")
print("--- by function and line")
for k, v in byfn.most_common(40): print(f"{v * 100 / n:5.1f}% {k}")
print("--- by outermost Lua frame")
for k, v in outer.most_common(25): print(f"{v * 100 / n:5.1f}% {k}")
