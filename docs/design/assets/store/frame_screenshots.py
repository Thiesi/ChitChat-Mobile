"""Frames raw 1080x2160 app captures with a caption for the Play listing. usage: frame_screenshots.py RAWDIR OUTDIR FONT EDGE"""
import sys,os,subprocess,pathlib,tempfile
from PIL import Image
raw,out,font,edge=sys.argv[1:5]
SHOTS=[("1-room","room","Where your people gather"),("2-rooms","rooms","All your rooms at a glance"),("3-direct","direct","Direct messages, simply"),
 ("4-welcome","welcome","Your community. Your server."),("5-photo","photo","Photos without your location"),("6-black","black-photo","Easy on OLED, easy on eyes"),
 ("7-report","report","Something off? Report it.")]
uri=lambda p: pathlib.Path(p).resolve().as_uri()
for name,src,cap in SHOTS:
    img=os.path.join(raw,src+".png"); w,h=Image.open(img).size; pw=790; ph=round(pw*h/w)
    html=f"""<!doctype html><meta charset=utf-8><style>@font-face{{font-family:B;src:url({uri(font)})}}html,body{{margin:0;background:#14111C}}
body{{width:1080px;height:1920px;overflow:hidden;position:relative;background:radial-gradient(circle at 540px 330px,rgba(255,181,71,.30),rgba(255,181,71,0) 620px) #14111C}}
h1{{font:74px/1.1 B;letter-spacing:-.02em;color:#F2EDF7;margin:0;position:absolute;left:0;right:0;top:0;height:290px;display:flex;align-items:center;justify-content:center;text-align:center}}
img{{position:absolute;left:{(1080-pw)//2}px;top:290px;width:{pw}px;height:{ph}px;border-radius:44px;box-shadow:0 0 0 3px #4a4358,0 24px 70px rgba(0,0,0,.55)}}</style><h1>{cap}</h1><img src="{uri(img)}">"""
    t=os.path.join(out,name+".html"); open(t,"w",encoding="utf-8").write(html); tmp=os.path.join(out,name+"-tall.png")
    subprocess.run([edge,"--headless=new","--disable-gpu","--hide-scrollbars","--allow-file-access-from-files","--user-data-dir="+os.path.join(out,"edge"),"--window-size=1080,2120","--screenshot="+os.path.abspath(tmp),uri(t)],check=True,capture_output=True)
    Image.open(tmp).convert("RGB").crop((0,0,1080,1920)).save(os.path.join(out,name+".png"),optimize=True); os.remove(tmp); os.remove(t); print(name,290+ph)
