"""Local spoof lab. Shows attack faces on this PC's screen while the phone records what its camera sees.

usage: server.py ATTACK_DIR OUT_DIR ADB_PATH      then open http://localhost:8099
Everything stays on this PC. Recordings contain faces: delete OUT_DIR when finished.
"""
import http.server, json, os, subprocess, sys, tarfile, time

ATTACK, OUT, ADB = sys.argv[1:4]
PKG = "com.faceedge.test"
os.makedirs(OUT, exist_ok=True)
files = sorted(f for f in os.listdir(ATTACK) if f.endswith(".jpg"))

def adb(*a, **k):
    return subprocess.run([ADB, *a], capture_output=True, **k)

def pull(label):
    path = f"{OUT}/{label}.tar"
    with open(path, "wb") as f:
        subprocess.run([ADB, "exec-out", "run-as", PKG, "tar", "-C", f"files/capture/{label}", "-cf", "-", "."], stdout=f)
    os.makedirs(f"{OUT}/{label}", exist_ok=True)
    with tarfile.open(path) as t:
        t.extractall(f"{OUT}/{label}", filter="data")
    os.remove(path)
    adb("shell", "run-as", PKG, "rm", "-rf", f"files/capture/{label}")
    return len([f for f in os.listdir(f"{OUT}/{label}") if f.endswith(".png")])

PAGE = """<!doctype html><meta charset=utf8><title>Spoof lab</title><style>
body{margin:0;background:#111;color:#eee;font:20px system-ui;height:100vh;overflow:hidden}
#menu{padding:30px;max-width:900px}button{font-size:20px;padding:12px 20px;margin:8px 0;display:block}
#stage{display:none;position:fixed;inset:0;background:#777;overflow:hidden}
#stage img{position:absolute;left:50%;top:50%;max-width:none}#s{color:#ffd54a}</style>
<div id=menu><h2>Spoof lab</h2>
<button onclick="real('glasses')">1a. Record the real you WITH glasses (30 s)</button>
<button onclick="real('bare')">1b. Record the real you WITHOUT glasses (30 s)</button>
Start close, then slowly move the phone to arm's length. Keep the recording screen open until it closes itself.
<p>Your own photos for the attack (stay on this PC): <input type=file id=mine multiple accept="image/*"></p>
<button onclick="attack()">2. Attack test (about 4 min)</button>
Point the phone's front camera at this screen, 30-50 cm away, propped up and level, so the face fills about half the preview.
<p id=s></p></div><div id=stage><img id=i></div><script>
const F=__FILES__,S=x=>document.getElementById('s').textContent=x,wait=t=>new Promise(r=>setTimeout(r,t));
const post=(u,b)=>fetch(u,{method:'POST',body:JSON.stringify(b||{})}).then(r=>r.json());
async function real(L){S('Recording on the phone…');await post('/start',{label:L,seconds:30});await wait(33000);S('Copying…');
 const r=await post('/pull',{label:L});S('Saved '+r.n+' frames: '+L)}
async function attack(){const mine=[...document.getElementById('mine').files].map((f,k)=>['mine'+k,URL.createObjectURL(f)]);
 let list=F.map(f=>[f,'/img/'+f]);list=[...mine,...mine,...mine,...list].slice(0,110);
 await document.documentElement.requestFullscreen().catch(()=>{});
 stage.style.display='block';const total=list.length*2000+6000;await post('/start',{label:'attack',seconds:Math.ceil(total/1000)});await wait(3000);
 const log=[];for(let k=0;k<list.length;k++){const im=document.getElementById('i');im.src=list[k][1];await im.decode().catch(()=>{});
  const size=[.7,.9,1.1][k%3]*innerHeight,move=k%2;im.style.height=size+'px';const t0=performance.now();const w=Date.now();
  while(performance.now()-t0<2000){const t=(performance.now()-t0)/1000,a=move?1:0;
   im.style.transform=`translate(-50%,-50%) translate(${a*25*Math.sin(3*t)}px,${a*15*Math.cos(2*t)}px) rotate(${a*4*Math.sin(2*t)}deg) scale(${1+a*.06*Math.sin(4*t)})`;
   await new Promise(requestAnimationFrame)}
  log.push({file:list[k][0],from:w,to:Date.now(),size:[.7,.9,1.1][k%3],moving:!!move})}
 stage.style.display='none';document.exitFullscreen().catch(()=>{});S('Copying…');await wait(4000);
 const r=await post('/pull',{label:'attack',log});S('Saved '+r.n+' attack frames. Done!')}
</script>"""

class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def send(self, body, kind):
        self.send_response(200); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body)))
        self.end_headers(); self.wfile.write(body)

    def do_GET(self):
        name = self.path.removeprefix("/img/")
        if name in files: self.send(open(f"{ATTACK}/{name}", "rb").read(), "image/jpeg")
        elif self.path == "/": self.send(PAGE.replace("__FILES__", json.dumps(files)).encode(), "text/html")
        else: self.send_error(404)

    def do_POST(self):
        # Only this page may drive the phone, not other websites open in the browser.
        if self.headers.get("Origin") != f"http://{self.headers.get('Host')}" or self.headers.get("Host") != "localhost:8099":
            return self.send_error(403)
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        label = body["label"] if body["label"] in ("glasses", "bare", "attack") else "real"
        if self.path == "/start":
            adb("shell", "am", "force-stop", PKG)
            adb("shell", "am", "start", "-n", f"{PKG}/com.faceedge.CaptureActivity", "--es", "label", label, "--ei", "seconds", str(int(body["seconds"])))
            result = {}
        else:
            t = time.time(); phone = int(adb("shell", "date", "+%s%3N", text=True).stdout.strip()); offset = phone - (t + time.time()) * 500
            n = pull(label); result = {"n": n}
            json.dump({"offset_ms": offset, "slides": body.get("log", [])}, open(f"{OUT}/{label}.json", "w"))
            print(label, n, "frames, clock offset", round(offset), "ms", flush=True)
        self.send(json.dumps(result).encode(), "application/json")

print("Open http://localhost:8099", flush=True)
http.server.ThreadingHTTPServer(("127.0.0.1", 8099), H).serve_forever()
