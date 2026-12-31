# -*- coding: utf-8 -*-
import os, sys, glob
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw
SRC = "deliverables/design/screens"
BG=(244,247,245); INK=(14,23,32); MUT=(104,117,127); GREEN=(14,159,110)
files = sorted(glob.glob(SRC+"/*.png"))
PW=250
def sheet(items, path, title):
    cell_w = PW*2+28
    cell_h = int(PW*2340/1080)+58
    cols=4
    rows=(len(items)+cols-1)//cols
    W=cell_w*cols+20; H=cell_h*rows+96
    im=Image.new("RGB",(W,H),BG); d=ImageDraw.Draw(im)
    AR.draw(im,(W/2,22),title,42,INK,"center")
    for i,f in enumerate(items):
        n=os.path.basename(f)[:-4]
        label=n.split("_",1)[1].replace("_"," ")
        x=20+(i%cols)*cell_w; y=92+(i//cols)*cell_h
        AR.draw(im,(x+cell_w/2-14,y-2),label,22,INK,"center")
        for k,mode in enumerate(("night","day")):
            src=f"design/screens/{n}_{mode}.png"
            s=Image.open(src); s=s.resize((PW,int(s.height*PW/s.width)),Image.LANCZOS)
            im.paste(s,(x+k*(PW+14),y+26))
            d.rectangle([x+k*(PW+14),y+26,x+k*(PW+14)+PW-1,y+26+s.height-1],outline=(212,220,216))
    im.save(path); return im
total = len(files)
for i in range(0, total, 8):
    chunk = files[i:i + 8]
    lo, hi = i + 1, i + len(chunk)
    sheet(chunk, f"deliverables/design/00_gallery_{i // 8 + 1}.png",
          f"الواجهات {lo}–{hi} من {total} في الوضعين")
print("ok")
