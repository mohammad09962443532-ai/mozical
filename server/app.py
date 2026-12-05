import json, os, secrets, uuid
from pathlib import Path
from flask import Flask, jsonify, request, send_from_directory

ROOT=Path(__file__).resolve().parent
DATA=ROOT/"data"; MUSIC=ROOT/"uploads"/"music"; COVERS=ROOT/"uploads"/"covers"
for p in (DATA,MUSIC,COVERS): p.mkdir(parents=True,exist_ok=True)
MANIFEST=DATA/"manifest.json"
app=Flask(__name__); app.config["MAX_CONTENT_LENGTH"]=100*1024*1024
PASSWORD=os.environ.get("ADMIN_PASSWORD","")

def read_data():
    return json.loads(MANIFEST.read_text(encoding="utf-8")) if MANIFEST.exists() else {"version":0,"songs":[]}
def write_data(d):
    tmp=MANIFEST.with_suffix(".tmp"); tmp.write_text(json.dumps(d,ensure_ascii=False,indent=2),encoding="utf-8"); tmp.replace(MANIFEST)
def admin():
    return bool(PASSWORD) and secrets.compare_digest(request.headers.get("X-Admin-Password",""),PASSWORD)

@app.get("/api/health")
def health(): return jsonify(status="ok",service="Musical API")
@app.get("/api/songs")
def songs(): return jsonify(read_data())
@app.get("/media/music/<path:name>")
def music(name): return send_from_directory(MUSIC,name)
@app.get("/media/covers/<path:name>")
def cover(name): return send_from_directory(COVERS,name)

@app.post("/api/admin/songs")
def add_song():
    if not admin(): return jsonify(error="unauthorized"),401
    audio=request.files.get("audio"); title=request.form.get("title","").strip()
    artist=request.form.get("artist","").strip()
    if not audio or not title: return jsonify(error="title and audio are required"),400
    ext=Path(audio.filename or "").suffix.lower()
    if ext not in {".mp3",".m4a",".aac",".ogg",".wav",".flac"}: return jsonify(error="unsupported audio"),400
    sid=uuid.uuid4().hex; filename=sid+ext; audio.save(MUSIC/filename); cover_url=None
    cover=request.files.get("cover")
    if cover and cover.filename:
        cext=Path(cover.filename).suffix.lower()
        if cext not in {".jpg",".jpeg",".png",".webp"}:
            (MUSIC/filename).unlink(missing_ok=True); return jsonify(error="unsupported cover"),400
        cname=sid+cext; cover.save(COVERS/cname); cover_url="/media/covers/"+cname
    d=read_data(); d["songs"].append({"id":sid,"title":title,"artist":artist,"audio_url":"/media/music/"+filename,"cover_url":cover_url})
    write_data(d); return jsonify(ok=True,id=sid),201

@app.post("/api/admin/publish")
def publish():
    if not admin(): return jsonify(error="unauthorized"),401
    d=read_data(); d["version"]=int(d.get("version",0))+1; write_data(d)
    return jsonify(ok=True,version=d["version"],songs=len(d["songs"]))

if __name__=="__main__":
    # Development server only; deploy with HTTPS and a production WSGI server.
    app.run(host="127.0.0.1",port=5000,debug=False)
