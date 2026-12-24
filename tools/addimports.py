import os,re
need={'FiguraBufferSource':'org.figuramc.figura.model.rendering.buffer.FiguraBufferSource','LightCoordsUtil':'net.minecraft.util.LightCoordsUtil','RecordingBufferSource':'org.figuramc.figura.model.rendering.buffer.RecordingBufferSource'}
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
for d,_,fs in os.walk(REPO + "/src/main/java"):
  for f in fs:
    if not f.endswith('.java'): continue
    p=os.path.join(d,f); s=open(p,encoding='utf-8').read(); o=s
    for k,v in need.items():
      pkg=v.rsplit('.',1)[0]
      if re.search(r'\b'+k+r'\b',s) and ('import '+v+';') not in s and ('package '+pkg+';') not in s:
        s=re.sub(r'(package [\w.]+;\n)', lambda m: m.group(1)+'\nimport '+v+';\n', s, count=1)
    if s!=o: open(p,'w',encoding='utf-8').write(s); print(f)
