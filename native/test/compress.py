"""Compression muxer against ffmpeg: compress.py <run.sh work folder>. ffmpeg plays the device's encoder; the result must keep every sound packet and the sync."""
import subprocess as sp, struct, sys, os, re, json
W=os.path.abspath(sys.argv[1]); H=os.path.dirname(os.path.abspath(__file__)); L=os.path.join(H,'../../app/src/main/lib'); D=os.path.join(W,'cmp'); os.makedirs(D,exist_ok=True)
JDK=os.path.dirname(os.path.dirname(os.path.realpath(sp.getoutput('which javac'))))
ff=lambda *a: sp.run(['ffmpeg','-v','error','-y',*map(str,a)],check=True)
def pr(f,s,e): return [l.split(',') for l in sp.run(['ffprobe','-v','error','-select_streams',s,'-show_entries',e,'-of','csv=p=0',f],capture_output=True,text=True).stdout.split()]
def md5(f,s): return sp.run(['ffmpeg','-v','error','-i',f,'-map','0:'+s,'-c','copy','-f','framehash','-hash','md5','-'],capture_output=True,text=True).stdout
def hashes(f,s): return [l.split(',')[-1].strip() for l in md5(f,s).splitlines() if not l.startswith('#')]
AB={'x86_64':('gcc',[]),'arm64-v8a':('aarch64-linux-gnu-gcc',['qemu-aarch64','-L','/usr/aarch64-linux-gnu']),'armeabi-v7a':('arm-linux-gnueabi-gcc',['qemu-arm','-L','/usr/arm-linux-gnueabi']),'x86':('i686-linux-gnu-gcc',['qemu-i386','-L','/usr/i686-linux-gnu'])}
for a,(cc,_) in AB.items(): sp.run([cc,'-I'+JDK+'/include','-I'+JDK+'/include/linux','-w','-o',f'{W}/cx-{a}',H+'/compress_harness.c','-ldl'],check=True)
def run(a,*x):
    env=dict(os.environ); r=AB[a][1]
    if r: r=r+['-E',f'LD_LIBRARY_PATH={W}/{a}']
    else: env['LD_LIBRARY_PATH']=f'{W}/{a}'
    return sp.run([*r,f'{W}/cx-{a}',f'{L}/{a}/libffmpeg.so',*map(str,x)],capture_output=True,text=True,env=env).stdout.strip()
V=['-f','lavfi','-i','testsrc2=s=1280x720:r=25:d=8']; A=['-f','lavfi','-i','sine=440:r=48000:d=8']
ff(*V,*A,*A,'-map','0:v','-map','1:a','-map','2:a','-c:v','libx264','-bf','3','-c:a:0','aac','-c:a:1','ac3','-metadata:s:a:0','language=fre','-metadata:s:a:1','language=eng',D+'/bframes.mp4')
ff('-f','lavfi','-i','testsrc2=s=720x576:r=25:d=8','-itsoffset','0.7',*A,'-map','0:v','-map','1:a','-vf','setsar=64/45','-c:v','libx264','-c:a','ac3','-b:a','384k',D+'/anamorphe.mkv')
ff('-f','lavfi','-i','testsrc2=s=1920x1080:r=50:d=6',*A,'-vf','interlace,setparams=field_mode=tff','-c:v','libx264','-flags','+ilme+ildct','-x264opts','tff=1:pic-struct=1','-c:a','eac3','-t','6',D+'/entrelace.mp4')
ff(*V,*A,'-output_ts_offset','4.2','-c:v','libx265','-x265-params','log-level=none','-c:a','aac',D+'/hevc.mkv')
bad=0
for name,hevc,w,h in [('bframes.mp4',1,848,480),('anamorphe.mkv',1,720,576),('entrelace.mp4',0,1280,720),('hevc.mkv',1,1280,720)]:
    src=f'{D}/{name}'; out={}
    info={a:run(a,'probe',src) for a in AB}; assert len(set(info.values()))==1,info
    v=[int(x) for x in info['x86_64'].split(':')[1].split()]; print(name,'->',info['x86_64'])
    pk=[p for p in pr(src,'v:0','packet=pts_time')]; first=float(pk[0][0]); fr=sorted(float(p[0]) for p in pk)
    es=f'{D}/{name}.{"h265" if hevc else "h264"}'
    enc=['-c:v','libx265','-x265-params','bframes=0:log-level=none:keyint=50:repeat-headers=0','-tag:v','hvc1'] if hevc else ['-c:v','libx264','-bf','0','-g','50']
    ff('-i',src,'-map','0:v','-fps_mode','passthrough','-s',f'{w}x{h}',*enc,'-an',es+'.mp4'); ff('-i',es+'.mp4','-c','copy','-bsf:v',('hevc' if hevc else 'h264')+'_mp4toannexb',es)
    d=open(es,'rb').read(); ps=pr(es,'v:0','packet=pos,size,flags'); ps=[(int(p[1]),int(p[0]),p[2]) if False else p for p in ps]
    # split: parameter sets first, as the device gives them apart
    st=[m.start() for m in re.finditer(b'\0\0\1',d)]; nal=lambda i:(d[st[i]+3]>>1&63) if hevc else d[st[i]+3]&31; ps_types=(32,33,34) if hevc else (7,8); slices=(lambda t:t<32) if hevc else (lambda t:t in(1,5))
    csd=b''; pics=[]; cur=b''; any_slice=False
    for i in range(len(st)):
        u=b'\0'+d[st[i]:(st[i+1] if i+1<len(st) else len(d))].rstrip(b'\0') ; t=nal(i)
        if t in ps_types:
            if not pics and not any_slice: csd+=u
        elif slices(t):
            fs=(d[st[i]+5]>>7) if hevc else (d[st[i]+4]>>7)
            if fs and cur and any_slice: pics.append((cur,key)); cur=b''
            cur+=u; any_slice=True; key=(16<=t<=21) if hevc else t==5
        else:
            if cur and any_slice: pics.append((cur,key)); cur=b''; any_slice=False
            if t not in (9,35): cur+=u
            any_slice=False
    if cur: pics.append((cur,key))
    n=min(len(pics),len(fr)); assert abs(len(pics)-len(fr))<=1,(len(pics),len(fr))
    with open(es+'.bin','wb') as f:
        f.write(struct.pack('<i',len(csd))+csd)
        for (b,k),t in zip(pics,fr): f.write(struct.pack('<qii',round((t-first)*1e6),int(k),len(b))+b)
    for a in AB:
        o=f'{D}/{name}.{a}.mp4'; r=run(a,'make',src,o,hevc,w,h,es+'.bin'); out[a]=open(o,'rb').read()
        if a=='x86_64': msg=r
    same=len(set(out.values()))==1; o=f'{D}/{name}.x86_64.mp4'
    err=sp.run(['ffmpeg','-v','error','-i',o,'-f','null','-'],capture_output=True,text=True).stderr
    x,y=hashes(src,'a'),hashes(o,'a'); so=len(x)-len(y)<=1 and x[:len(y)]==y and int(pr(o,'a:0','stream=nb_frames')[0][0])>=len(pr(src,'a:0','packet=size'))  # all are in the file; ffprobe may leave out the last 21 ms
    ao,ai=[float(p[0]) for p in pr(o,'a:0','packet=pts_time')],[float(p[0]) for p in pr(src,'a:0','packet=pts_time')]
    vo=sorted(float(p[0]) for p in pr(o,'v:0','packet=pts_time')); gap=[(x-ao[5])-(y-ai[5]) for x,y in zip(vo,fr)]
    dar=lambda f: pr(f,'v:0','stream=width,height,display_aspect_ratio')[0]
    ok=same and not err and so and max(map(abs,gap))<0.002 and len(vo)==n; bad+=not ok
    print('  ',msg,'| 4 ABI identiques',same,'| son identique',so,'| écart image/son max %.1f ms'%(1000*max(map(abs,gap))),'| erreurs',len(err.splitlines()),'|',dar(src),'->',dar(o),'OK' if ok else 'ECHEC'); 
    if err: print(err[:300])
print('compression : tests OK' if not bad else f'{bad} echecs')
