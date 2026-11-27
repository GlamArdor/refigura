# usage: python tools/jfrcat.py [thread prefix]: samples of a thread (build/samples.txt) put into the first matching category
import re, collections, sys, os
want = sys.argv[1] if len(sys.argv) > 1 else "Render thread"
CATS = [
    ("figura pivots-only pass", "Avatar.prepareWorkerDraw"),
    ("figura updateMatrices on main", "Avatar.updateMatrices"),
    ("figura full draw on main (FiguraSubmitter/render)", "Avatar.render"),
    ("figura job waits/runs on main", "AvatarJobs"),
    ("figura applyAnimations", "Avatar.applyAnimations"),
    ("figura tick", "AvatarManager.tickLoadedAvatars"),
    ("figura other drawAvatar", "figura$drawAvatar"),
    ("vanilla getOrAddDraw", "Group.getOrAddDraw"),
    ("figura replay into buffers", "RecordingBufferSource"),
    ("items (ItemFeatureRenderer)", "ItemFeatureRenderer"),
    ("custom feature build other", "CustomFeatureRenderer"),
    ("model feature (vanilla models)", "ModelFeatureRenderer"),
    ("staged upload", "StagedVertexBuffer.upload"),
    ("text/nameplates", "TextFeatureRenderer"),
    ("entity submit other", "EntityRenderDispatcher.submit"),
    ("extract render states", "extractRenderState"),
    ("level chunks", "SectionRenderDispatcher"),
    ("gui", "GuiRenderer"),
    ("figura other", "figura"),
]
c = collections.Counter(); n = 0
for e in txt.split("jdk.ExecutionSample {")[1:] if (txt := open(os.path.join(os.path.dirname(__file__), "..", "build", "samples.txt"), encoding="utf-8", errors="replace").read()) else []:
    m = re.search(r'sampledThread = "([^"]*)"', e)
    if not m or not m.group(1).startswith(want): continue
    n += 1
    fr = re.findall(r"^\s+([\w.$<>/]+)\(.*?\)\s+line:", e, re.M)
    s = "\n".join(fr)
    for name, key in CATS:
        if key in s:
            c[name] += 1; break
    else:
        c["(rest) " + (fr[0].rsplit(".", 2)[-2] + "." + fr[0].rsplit(".", 1)[-1] if fr else "?")] += 1
print("samples", n)
for k, v in c.most_common(40): print(f"{v * 100 / n:5.1f}% {k}")
