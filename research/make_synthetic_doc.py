import cv2, numpy as np
rng=np.random.default_rng(1)
W,H=1280,960
img=np.full((H,W,3),(235,238,240),np.uint8)        # slightly warm/bluish paper
paper=img.copy()
def txt(t,org,sc,col,th=1): cv2.putText(paper,t,org,cv2.FONT_HERSHEY_SIMPLEX,sc,col,th,cv2.LINE_AA)
txt("Catatan Kuliah - Fisika Dasar",(60,90),1.6,(30,30,30),3)
for i in range(8): txt(f"{i+1}. Hukum Newton kedua: F = m a, satuan N (kg m/s^2)",(60,170+i*52),0.9,(40,40,40),2)
for i in range(4): txt(f"pensil tipis: catatan kecil nomor {i+1} ~ ~ ~",(60,600+i*45),0.8,(165,165,165),1)   # faint pencil
txt("PENTING (pulpen biru)",(700,600),0.9,(190,60,20),2)
txt("tanda merah",(700,650),0.9,(40,40,210),2)
cv2.rectangle(paper,(700,700),(1180,745),(90,235,250),-1)   # yellow highlighter
txt("stabilo kuning",(710,735),0.9,(40,40,40),2)
for y in range(780,940,40): cv2.line(paper,(60,y),(1220,y),(205,200,195),1)  # grid/ruled lines
cv2.rectangle(paper,(1000,160),(1220,330),(70,70,70),-1)   # dark block (photo)
cv2.circle(paper,(1110,245),45,(150,150,150),-1)
paper=paper.astype(np.uint8)
# lighting: strong gradient + soft shadow blob + hard shadow edge
yy,xx=np.mgrid[0:H,0:W].astype(np.float32)
light=0.95-0.35*(xx/W)+0.05*(yy/H)
blob=np.exp(-(((xx-300)/160)**2+((yy-420)/120)**2)); light-=0.28*blob
light[:, :]*=np.where((yy>700)&(xx<560),0.72,1.0)
light=cv2.GaussianBlur(light,(0,0),3)
shot=paper.astype(np.float32)*light[...,None]
shot+=rng.normal(0,4,shot.shape)                  # sensor noise / paper grain
shot=np.clip(shot,0,255).astype(np.uint8)
cv2.imwrite('synthetic_shadowed.png',shot)
cv2.imwrite('ground_truth.png',paper.astype(np.uint8))
