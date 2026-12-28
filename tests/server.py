"""Simulated IPTV server for RecorderTest: python3 server.py <media folder>
The folder holds src.mp4, src.ts, ts/master.m3u8, ts/muxed.m3u8, fm/master.m3u8, aes/v.m3u8, drm.m3u8 and page.html, made with ffmpeg."""
import http.server,io,time,os,sys,re
SEEN=set(); T0=time.time(); ROOT=sys.argv[1]
class H(http.server.SimpleHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def __init__(s,*a,**k): super().__init__(*a,directory=ROOT,**k)
    def log_message(s,*a): pass
    def do_GET(s):
        p=s.path.split('?')[0]
        if p=='/redir': s.send_response(302); s.send_header('Location','/ts/master.m3u8'); s.send_header('Content-Length','0'); s.end_headers(); return
        if p=='/live/v.m3u8':   # sliding window of 5 segments, one new every second
            n=int(time.time()-T0); segs=[f for f in os.listdir(ROOT+'/ts') if f.endswith('.ts')]; segs.sort(key=lambda f:int(re.findall(r'\d+',f)[0]))
            b='#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:%d\n'%n
            for i in range(n,n+5): b+=('#EXT-X-DISCONTINUITY\n' if i%len(segs)==0 else '')+'#EXTINF:2.0,\n../ts/%s\n'%segs[i%len(segs)]
            b=b.encode(); s.send_response(200); s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b); return
        if p=='/drop.mp4':   # cuts the first connection halfway, then honours Range
            d=open(ROOT+'/src.mp4','rb').read(); r=s.headers.get('Range'); o=int(re.findall(r'\d+',r)[0]) if r else 0
            s.send_response(206 if r else 200); s.send_header('Content-Length',str(len(d)-o)); s.end_headers()
            s.wfile.write(d[o:] if r else d[:len(d)//2]); s.wfile.flush(); s.close_connection=True; return
        if p=='/flaky/v.m3u8':  # every segment breaks halfway the first time
            b=open(ROOT+'/ts/v.m3u8','rb').read(); s.send_response(200); s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b); return
        if p.startswith('/flaky/'):
            d=open(ROOT+'/ts/'+p[7:],'rb').read(); s.send_response(200); s.send_header('Content-Length',str(len(d))); s.end_headers(); again=p in SEEN; SEEN.add(p)
            s.wfile.write(d if again else d[:len(d)//2]); s.wfile.flush(); s.close_connection=not again; return
        if p=='/stream':     # endless live TS over HTTP
            d=open(ROOT+'/src.ts','rb').read(); s.send_response(200); s.send_header('Connection','close'); s.end_headers()
            try:
                for i in range(0,len(d),18800): s.wfile.write(d[i:i+18800]); time.sleep(.03)
                time.sleep(30)
            except OSError: pass
            s.close_connection=True; return
        super().do_GET()
    def send_head(s):   # Range support for static files
        r=s.headers.get('Range'); f=s.translate_path(s.path)
        if not r or not os.path.isfile(f): return super().send_head()
        a,b=re.match(r'bytes=(\d+)-(\d*)',r).groups(); a=int(a); b=int(b) if b else os.path.getsize(f)-1
        d=open(f,'rb').read()[a:b+1]; s.send_response(206); s.send_header('Content-Length',str(len(d))); s.end_headers(); return io.BytesIO(d)
http.server.ThreadingHTTPServer(('127.0.0.1',8099),H).serve_forever()
