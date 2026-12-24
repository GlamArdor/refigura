import re,collections,sys
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
txt=open(REPO + "/build/samples.txt",encoding="utf-8",errors="replace").read()
events=txt.split("jdk.ExecutionSample {")
selfc=collections.Counter(); incl=collections.Counter(); n=0
for e in events[1:]:
    if ('sampledThread = "main"' not in e) or ("GameRenderer.render(" not in e): continue
    frames=re.findall(r"^\s+([\w.$<>/]+)\(.*?\)\s+line:", e, re.M)
    if not frames: continue
    n+=1
    selfc[frames[0]]+=1
    seen=set()
    for f in frames:
        key=f
        if key in seen: continue
        seen.add(key)
        incl[key]+=1
print("render thread samples:",n)
print("--- self top 30")
for k,v in selfc.most_common(30): print(f"{v*100/n:5.1f}% {k}")
print("--- inclusive figura top 45")
for k,v in [x for x in incl.most_common(4000) if "figura" in x[0]][:45]: print(f"{v*100/n:5.1f}% {k}")
print("--- selected inclusive")
for k in ["org.figuramc.figura.lua.FiguraLuaRuntime.run","org.luaj.vm2.LuaClosure.execute","org.figuramc.figura.lua.FiguraLuaRuntime.setInstructionLimit","org.figuramc.figura.lua.LuaTypeManager.javaToLua","org.figuramc.figura.avatar.Avatar.flushQueuedEvents","org.figuramc.figura.lua.LuaTypeManager$3.invoke","java.lang.reflect.Method.invoke","org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.pushToBuffer","org.figuramc.figura.model.rendering.ImmediateFiguraRenderer$VertexBuffer.consume","org.figuramc.figura.model.PartCustomization.recalculate","org.figuramc.figura.animation.AnimationPlayer.tick","org.figuramc.figura.avatar.Avatar.applyAnimations"]:
    print(f"{incl.get(k,0)*100/max(n,1):5.1f}% {k}")
