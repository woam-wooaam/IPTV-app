"""Plays the provider: every film is the same video. Usage: server.py folder"""
import http.server, os, re, sys
folder = sys.argv[1]
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def do_GET(self):
        p = self.path.split("?")[0]
        name = "video.mp4" if re.match(r"/(movie|series|live)/", p) else os.path.basename(p)
        path = os.path.join(folder, name)
        if name not in ("video.mp4", "list.m3u", "logo.png", "poster.png"):
            self.send_response(404); self.send_header("Content-Length", "0"); self.end_headers(); return
        size = os.path.getsize(path); start, end = 0, size - 1
        m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if m: start = int(m.group(1)); end = int(m.group(2) or end)
        self.send_response(206 if m else 200)
        if m: self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(end - start + 1)); self.end_headers()
        with open(path, "rb") as f:
            f.seek(start); left = end - start + 1
            try:
                while left > 0:
                    b = f.read(min(65536, left)); self.wfile.write(b); left -= len(b)
            except OSError: self.close_connection = True
http.server.ThreadingHTTPServer(("0.0.0.0", 8000), H).serve_forever()
