# usage: python tools/nbtscripts.py <avatars folder with .nbt> <out folder>: every avatar's script files as <out>/<avatar>/<name>.lua
# (a small NBT reader: gzip, big endian; only the "scripts" compound is kept), and a list of identical files by SHA-256
import gzip, struct, sys, os, hashlib, collections

def read_nbt(data):
    pos = 0
    def u8():
        nonlocal pos; v = data[pos]; pos += 1; return v
    def i16():
        nonlocal pos; v = struct.unpack_from(">h", data, pos)[0]; pos += 2; return v
    def u16():
        nonlocal pos; v = struct.unpack_from(">H", data, pos)[0]; pos += 2; return v
    def i32():
        nonlocal pos; v = struct.unpack_from(">i", data, pos)[0]; pos += 4; return v
    def string():
        nonlocal pos; n = u16(); v = data[pos:pos + n].decode("utf-8", "replace"); pos += n; return v
    def payload(t):
        nonlocal pos
        if t == 1: return u8()
        if t == 2: return i16()
        if t == 3: return i32()
        if t == 4: pos += 8; return None
        if t == 5: pos += 4; return None
        if t == 6: pos += 8; return None
        if t == 7:
            n = i32(); v = data[pos:pos + n]; pos += n; return v
        if t == 8: return string()
        if t == 9:
            et = u8(); n = i32(); return [payload(et) for _ in range(n)]
        if t == 10:
            d = {}
            while True:
                tt = u8()
                if tt == 0: return d
                name = string(); d[name] = payload(tt)
        if t == 11:
            n = i32(); pos += 4 * n; return None
        if t == 12:
            n = i32(); pos += 8 * n; return None
        raise ValueError("tag %d" % t)
    t = u8(); string()
    return payload(t)

src, out = sys.argv[1], sys.argv[2]
by_hash = collections.defaultdict(list)
for f in sorted(os.listdir(src)):
    if not f.endswith(".nbt"): continue
    root = read_nbt(gzip.open(os.path.join(src, f)).read())
    scripts = root.get("scripts") or {}
    d = os.path.join(out, f[:10])
    os.makedirs(d, exist_ok=True)
    for name, body in scripts.items():
        if not isinstance(body, (bytes, bytearray)): continue
        h = hashlib.sha256(body).hexdigest()
        by_hash[h].append(f[:10] + "/" + name)
        with open(os.path.join(d, name.replace("/", "__") + ".lua"), "wb") as w:
            w.write(body)
with open(os.path.join(out, "hashes.txt"), "w", encoding="utf-8") as w:
    for h, names in sorted(by_hash.items(), key=lambda x: -len(x[1])):
        w.write(h + " " + str(len(names)) + " " + " ".join(names) + "\n")
print(len(by_hash), "different files")
