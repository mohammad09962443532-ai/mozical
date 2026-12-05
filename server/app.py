import os
import re
import sqlite3
import uuid
from pathlib import Path
from functools import wraps
from flask import Flask, jsonify, request, send_from_directory, render_template

ROOT = Path(__file__).resolve().parent
DATA = Path(os.environ.get("MUSICAL_DATA_DIR", ROOT / "data"))
MEDIA = Path(os.environ.get("MUSICAL_MEDIA_DIR", ROOT / "media"))
DB = Path(os.environ.get("MUSICAL_DB", DATA / "musical.sqlite3"))
ADMIN_PASSWORD = os.environ.get("MUSICAL_ADMIN_PASSWORD", "")

DATA.mkdir(parents=True, exist_ok=True)
MEDIA.mkdir(parents=True, exist_ok=True)

app = Flask(__name__, template_folder="templates")
app.config["MAX_CONTENT_LENGTH"] = 120 * 1024 * 1024

AUDIO_EXTENSIONS = {".mp3", ".m4a", ".aac", ".ogg", ".wav", ".flac"}
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}


def db():
    con = sqlite3.connect(DB)
    con.row_factory = sqlite3.Row
    return con


def init_db():
    with db() as con:
        con.executescript("""
        CREATE TABLE IF NOT EXISTS songs (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            artist TEXT NOT NULL,
            category TEXT NOT NULL DEFAULT '',
            audio_file TEXT NOT NULL,
            cover_file TEXT DEFAULT '',
            published INTEGER NOT NULL DEFAULT 0,
            created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
        );
        CREATE TABLE IF NOT EXISTS categories (
            name TEXT PRIMARY KEY
        );
        CREATE TABLE IF NOT EXISTS settings (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
        );
        INSERT OR IGNORE INTO settings(key,value) VALUES('version','1');
        """)


init_db()


def admin_required(fn):
    @wraps(fn)
    def wrapped(*args, **kwargs):
        if not ADMIN_PASSWORD:
            return jsonify(error="مدیر سرور هنوز رمز MUSICAL_ADMIN_PASSWORD را تنظیم نکرده است."), 503
        supplied = request.headers.get("X-Admin-Password", "")
        if not supplied or supplied != ADMIN_PASSWORD:
            return jsonify(error="رمز مدیریت نادرست است."), 401
        return fn(*args, **kwargs)
    return wrapped


def public_song(row):
    return {
        "id": row["id"],
        "title": row["title"],
        "artist": row["artist"],
        "category": row["category"],
        "audioUrl": f"/media/{row['audio_file']}",
        "coverUrl": f"/media/{row['cover_file']}" if row["cover_file"] else ""
    }


def bump_version(con):
    row = con.execute("SELECT value FROM settings WHERE key='version'").fetchone()
    version = int(row["value"]) + 1 if row else 2
    con.execute("INSERT OR REPLACE INTO settings(key,value) VALUES('version',?)", (str(version),))
    return version


@app.get("/")
def index():
    return jsonify(service="Musical API", status="running")


@app.get("/admin")
def admin():
    return send_from_directory(ROOT / "templates", "admin.html")


@app.get("/api/v1/manifest")
def manifest():
    with db() as con:
        version = int(con.execute("SELECT value FROM settings WHERE key='version'").fetchone()["value"])
        rows = con.execute("SELECT * FROM songs WHERE published=1 ORDER BY created_at DESC").fetchall()
    return jsonify(version=version, songs=[public_song(row) for row in rows])


@app.get("/api/v1/songs")
def songs():
    with db() as con:
        rows = con.execute("SELECT * FROM songs WHERE published=1 ORDER BY created_at DESC").fetchall()
    return jsonify(songs=[public_song(row) for row in rows])


@app.get("/media/<path:filename>")
def media(filename):
    return send_from_directory(MEDIA, filename, as_attachment=False)


@app.get("/api/admin/songs")
@admin_required
def admin_songs():
    with db() as con:
        rows = con.execute("SELECT * FROM songs ORDER BY created_at DESC").fetchall()
    return jsonify(songs=[
        {**public_song(row), "published": bool(row["published"])}
        for row in rows
    ])


@app.get("/api/admin/categories")
@admin_required
def admin_categories():
    with db() as con:
        rows = con.execute("SELECT name FROM categories ORDER BY name").fetchall()
    return jsonify(categories=[row["name"] for row in rows])


@app.post("/api/admin/categories")
@admin_required
def add_category():
    name = (request.form.get("name") or "").strip()
    if not name or len(name) > 60:
        return jsonify(error="نام دسته‌بندی معتبر نیست."), 400
    with db() as con:
        con.execute("INSERT OR IGNORE INTO categories(name) VALUES(?)", (name,))
    return jsonify(ok=True, name=name)


@app.delete("/api/admin/categories/<path:name>")
@admin_required
def delete_category(name):
    with db() as con:
        con.execute("DELETE FROM categories WHERE name=?", (name,))
    return jsonify(ok=True)


@app.post("/api/admin/songs")
@admin_required
def add_song():
    title = (request.form.get("title") or "").strip()
    artist = (request.form.get("artist") or "").strip()
    category = (request.form.get("category") or "").strip()
    audio = request.files.get("audio")
    cover = request.files.get("cover")

    if not title or not artist or not audio:
        return jsonify(error="عنوان، خواننده و فایل آهنگ الزامی است."), 400
    audio_ext = Path(audio.filename or "").suffix.lower()
    if audio_ext not in AUDIO_EXTENSIONS:
        return jsonify(error="قالب آهنگ پشتیبانی نمی‌شود."), 400
    cover_ext = Path(cover.filename or "").suffix.lower() if cover and cover.filename else ""
    if cover_ext and cover_ext not in IMAGE_EXTENSIONS:
        return jsonify(error="قالب تصویر جلد پشتیبانی نمی‌شود."), 400

    song_id = uuid.uuid4().hex
    audio_name = f"{song_id}{audio_ext}"
    audio.save(MEDIA / audio_name)

    cover_name = ""
    if cover and cover_ext:
        cover_name = f"{song_id}{cover_ext}"
        cover.save(MEDIA / cover_name)

    with db() as con:
        con.execute("""
            INSERT INTO songs(id,title,artist,category,audio_file,cover_file,published)
            VALUES(?,?,?,?,?,?,0)
        """, (song_id, title, artist, category, audio_name, cover_name))
        if category:
            con.execute("INSERT OR IGNORE INTO categories(name) VALUES(?)", (category,))
    return jsonify(ok=True, id=song_id, message="آهنگ ثبت شد؛ برای نمایش در برنامه انتشار را بزن."), 201


@app.delete("/api/admin/songs/<song_id>")
@admin_required
def delete_song(song_id):
    with db() as con:
        row = con.execute("SELECT audio_file,cover_file FROM songs WHERE id=?", (song_id,)).fetchone()
        if not row:
            return jsonify(error="آهنگ پیدا نشد."), 404
        con.execute("DELETE FROM songs WHERE id=?", (song_id,))
    for filename in (row["audio_file"], row["cover_file"]):
        if filename:
            try:
                (MEDIA / filename).unlink(missing_ok=True)
            except OSError:
                app.logger.exception("Could not delete media file")
    return jsonify(ok=True)


@app.post("/api/admin/publish")
@admin_required
def publish():
    with db() as con:
        con.execute("UPDATE songs SET published=1")
        version = bump_version(con)
    return jsonify(ok=True, version=version, message="فهرست جدید منتشر شد.")


@app.get("/health")
def health():
    return jsonify(ok=True)


if __name__ == "__main__":
    app.run(host=os.environ.get("HOST", "127.0.0.1"),
            port=int(os.environ.get("PORT", "5000")),
            debug=False)
