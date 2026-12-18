import cv2, numpy as np
def odd(v): v=int(v); return v if v%2 else v+1

def estimate_bg(bgr, work=480, close_k=9, med_k=3, sigma=1.0):
    h,w=bgr.shape[:2]; k=work/max(w,h)
    small=cv2.resize(bgr,None,fx=k,fy=k,interpolation=cv2.INTER_AREA) if k<1 else bgr.copy()
    ker=cv2.getStructuringElement(cv2.MORPH_ELLIPSE,(close_k,close_k))
    bg=cv2.morphologyEx(small,cv2.MORPH_CLOSE,ker)
    bg=cv2.medianBlur(bg,med_k)
    bgf=bg.astype(np.float32)
    # --- non-paper regions (big dark blocks / photos): bg much darker than nearby paper
    g=bgf.mean(axis=2)
    r=odd(max(21,int(0.18*max(g.shape))))
    ref=cv2.dilate(g,cv2.getStructuringElement(cv2.MORPH_ELLIPSE,(r,r)))
    ref=cv2.GaussianBlur(ref,(0,0),r/6)
    mx=bgf.max(axis=2); mn=bgf.min(axis=2)
    sat=(mx-mn)/np.maximum(mx,1)
    colored=sat>np.median(sat)+0.22          # highlighter / colour fills: not paper
    paper=((g>=0.62*ref)&(~colored)).astype(np.float32)
    paper=cv2.erode(paper,np.ones((3,3),np.uint8))     # keep a margin from the dark edge
    if paper.min()<1:
        filled=bgf.copy()
        for s in (6,18,54):                 # progressive normalised-convolution fill
            num=cv2.GaussianBlur(bgf*paper[...,None],(0,0),s)
            den=cv2.GaussianBlur(paper,(0,0),s)[...,None]
            cand=num/np.maximum(den,1e-4)
            use=(paper[...,None]<1)&(den>0.02)&(filled==bgf)   # not yet replaced
            filled=np.where(use,cand,filled)
        bgf=np.where(paper[...,None]>0,bgf,filled)
    bgf=cv2.GaussianBlur(bgf,(0,0),sigma)
    # safety floor
    for c in range(3): bgf[...,c]=np.maximum(bgf[...,c],0.35*np.percentile(bgf[...,c],95))
    bgf=np.clip(bgf,1,255).astype(np.uint8)
    return cv2.resize(bgf,(w,h),interpolation=cv2.INTER_LINEAR)

def yuliusdoc(bgr, C=14, dark_t=185, bp=12., wp=236., gam=1.35, clahe_clip=1.5, dbg=None):
    h,w=bgr.shape[:2]
    bgf=estimate_bg(bgr)
    norm=cv2.divide(bgr,bgf,scale=255.0)
    lab=cv2.cvtColor(norm,cv2.COLOR_BGR2Lab); L,a,b=cv2.split(lab)
    L=cv2.createCLAHE(clahe_clip,(8,8)).apply(L)
    norm2=cv2.cvtColor(cv2.merge([L,a,b]),cv2.COLOR_Lab2BGR)
    x=np.arange(256,dtype=np.float32)
    lut=(np.clip((x-bp)/(wp-bp),0,1)**gam*255).astype(np.uint8)
    lev=cv2.LUT(norm2,lut)
    gray=cv2.cvtColor(norm2,cv2.COLOR_BGR2GRAY); g3=cv2.GaussianBlur(gray,(3,3),0)
    blk=odd(np.clip(max(w,h)/40,15,61))
    ad=cv2.adaptiveThreshold(g3,255,cv2.ADAPTIVE_THRESH_GAUSSIAN_C,cv2.THRESH_BINARY_INV,blk,C)
    dark=(g3<dark_t).astype(np.uint8)*255
    hsv=cv2.cvtColor(norm2,cv2.COLOR_BGR2HSV)
    sat=((hsv[...,1]>70)&(hsv[...,2]>60)).astype(np.uint8)*255
    mask=cv2.bitwise_or(cv2.bitwise_or(ad,dark),sat)
    minA=max(3,int(w*h/600000))
    n,labels,stats,_=cv2.connectedComponentsWithStats(mask,connectivity=8)
    keep=np.zeros(n,np.uint8); keep[1:]=(stats[1:,cv2.CC_STAT_AREA]>=minA)*255
    mask=keep[labels]
    mask=cv2.dilate(mask,cv2.getStructuringElement(cv2.MORPH_ELLIPSE,(3,3)))
    alpha=cv2.GaussianBlur(mask,(3,3),0); a3=cv2.merge([alpha]*3)
    out=cv2.add(cv2.multiply(lev,a3,scale=1/255.0),cv2.bitwise_not(a3))
    bl=cv2.GaussianBlur(out,(0,0),1.2); out=cv2.addWeighted(out,1.35,bl,-0.35,0)
    return out
