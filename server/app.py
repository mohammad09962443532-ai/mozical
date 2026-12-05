import os
import re
import sqlite3
import uuid
from pathlib import Path
from functools import wraps
from flask import Flask, jsonify, request, send_from_directory, render_template
from werkzeug.utils import secure_filename

ROOT = Path(__file__).resolve().parent
DATA = Path(os.environ.get("MUSICAL_DATA_DIR", ROOT / "data"))
MEDIA = Path(os.environ.get("MUSICAL_MEDIA_DIR", ROOT / "media"))
DB = Path(os.environ.get("MUSICAL_DB", DATA / "musical.sqlite3"))
ADMIN_PASSWORD = os.environ.get("MUSICAL_ADMIN_PASSWORD", "")

DATA.mkdir(parents=True, exist_ok=True)
MEDIA.mkdir(parents=True, exist_ok=True)

app = Flask(__name__, template_folder="templates")
app.config["MAX_CONTENT_LENGTH"] = int(os.environ.get("MUSICAL_MAX_UPLOAD_BYTES", str(2 * 1024 * 1024 * 1024)))

AUDIO_EXTENSIONS = {".mp3", ".m4a", ".aac", ".ogg", ".wav", ".flac"}
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}
VIDEO_EXTENSIONS = {".mp4", ".webm"}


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
            album TEXT NOT NULL DEFAULT '',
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
        INSERT OR IGNORE INTO settings(key,value) VALUES('intro_enabled','1');
        INSERT OR IGNORE INTO settings(key,value) VALUES('intro_muted','0');
        INSERT OR IGNORE INTO settings(key,value) VALUES('intro_volume','75');
        INSERT OR IGNORE INTO settings(key,value) VALUES('intro_fullscreen','1');
        INSERT OR IGNORE INTO settings(key,value) VALUES('intro_version','1');
        INSERT OR IGNORE INTO settings(key,value) VALUES('intro_file','');
        """)
        columns = {row[1] for row in con.execute("PRAGMA table_info(songs)").fetchall()}
        if "duration" not in columns:
            con.execute("ALTER TABLE songs ADD COLUMN duration REAL NOT NULL DEFAULT 0")
        if "album" not in columns:
            con.execute("ALTER TABLE songs ADD COLUMN album TEXT NOT NULL DEFAULT ''")


def get_setting(con, key, default=""):
    row = con.execute("SELECT value FROM settings WHERE key=?", (key,)).fetchone()
    return row["value"] if row else default


def set_setting(con, key, value):
    con.execute("INSERT OR REPLACE INTO settings(key,value) VALUES(?,?)", (key, str(value)))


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
        "album": row["album"] if "album" in row.keys() else "",
        "audioUrl": f"/media/{row['audio_file']}",
        "coverUrl": f"/media/{row['cover_file']}" if row["cover_file"] else "",
        "duration": float(row["duration"] or 0) if "duration" in row.keys() else 0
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


@app.get("/api/v1/config")
def public_config():
    with db() as con:
        enabled = get_setting(con, "intro_enabled", "1") == "1"
        muted = get_setting(con, "intro_muted", "0") == "1"
        volume = max(0, min(100, int(get_setting(con, "intro_volume", "75"))))
        version = int(get_setting(con, "intro_version", "1"))
        filename = get_setting(con, "intro_file", "")
    return jsonify(
        introEnabled=enabled,
        introMuted=muted,
        introVolume=volume,
        introFullscreen=get_setting(con, "intro_fullscreen", "1") == "1",
        introVersion=version,
        introUrl=f"/media/{filename}" if filename else ""
    )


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

    if not audio:
        return jsonify(error="فایل آهنگ الزامی است."), 400
    audio_ext = Path(audio.filename or "").suffix.lower()
    if audio_ext not in AUDIO_EXTENSIONS:
        return jsonify(error="قالب آهنگ پشتیبانی نمی‌شود."), 400
    cover_ext = Path(cover.filename or "").suffix.lower() if cover and cover.filename else ""
    if cover_ext and cover_ext not in IMAGE_EXTENSIONS:
        return jsonify(error="قالب تصویر جلد پشتیبانی نمی‌شود."), 400

    song_id = uuid.uuid4().hex
    audio_name = f"{song_id}{audio_ext}"
    audio_path = MEDIA / audio_name
    audio.save(audio_path)
    meta_title, meta_artist, album, genre, duration, embedded_cover, embedded_ext = read_audio_metadata(audio_path, audio.filename or audio_name)
    title = title or meta_title
    artist = artist or meta_artist
    category = category or genre

    cover_name = ""
    if cover and cover_ext:
        cover_name = f"{song_id}{cover_ext}"
        cover.save(MEDIA / cover_name)
    elif embedded_cover:
        cover_name = f"{song_id}{embedded_ext}"
        (MEDIA / cover_name).write_bytes(embedded_cover)

    with db() as con:
        con.execute("""
            INSERT INTO songs(id,title,artist,category,album,audio_file,cover_file,published,duration)
            VALUES(?,?,?,?,?,?,?,?,?)
        """, (song_id, title, artist, category, album, audio_name, cover_name, 0, duration))
        if category:
            con.execute("INSERT OR IGNORE INTO categories(name) VALUES(?)", (category,))
    return jsonify(ok=True, id=song_id, message="آهنگ ثبت شد؛ برای نمایش در برنامه انتشار را بزن."), 201


def read_audio_metadata(audio_path, original_name):
    """Read common audio tags and embedded artwork; gracefully fall back to filename."""
    title = Path(original_name).stem
    artist = "ناشناخته"
    genre = ""
    album = ""
    duration = 0.0
    cover_bytes = None
    cover_ext = ".jpg"
    try:
        from mutagen import File as MutagenFile
        from mutagen.id3 import ID3
        media = MutagenFile(str(audio_path), easy=True)
        if media:
            tags = media.tags or {}
            def first(keys):
                for key in keys:
                    value = tags.get(key)
                    if value:
                        return str(value[0] if isinstance(value, (list, tuple)) else value).strip()
                return ""
            title = first(("title", "TIT2")) or title
            artist = first(("artist", "albumartist", "TPE1")) or artist
            genre = first(("genre", "TCON"))
            album = first(("album", "TALB"))
            duration = float(getattr(getattr(media, "info", None), "length", 0) or 0)
        # ID3 artwork (MP3)
        try:
            id3 = ID3(str(audio_path))
            pics = id3.getall("APIC")
            if pics:
                cover_bytes = pics[0].data
                cover_ext = ".png" if "png" in (pics[0].mime or "") else ".jpg"
        except Exception:
            pass
        # MP4/M4A artwork
        if cover_bytes is None:
            try:
                raw = MutagenFile(str(audio_path))
                covr = (raw.tags or {}).get("covr") if raw else None
                if covr:
                    cover_bytes = bytes(covr[0])
                    cover_ext = ".png" if "png" in str(type(covr[0])).lower() else ".jpg"
            except Exception:
                pass
        # FLAC pictures
        if cover_bytes is None:
            try:
                raw = MutagenFile(str(audio_path))
                pictures = getattr(raw, "pictures", []) if raw else []
                if pictures:
                    cover_bytes = pictures[0].data
                    cover_ext = ".png" if "png" in (pictures[0].mime or "") else ".jpg"
            except Exception:
                pass
    except Exception:
        pass
    # Common filename convention: Artist - Title
    if artist == "ناشناخته" and " - " in title:
        possible_artist, possible_title = title.split(" - ", 1)
        if possible_artist.strip() and possible_title.strip():
            artist, title = possible_artist.strip(), possible_title.strip()
    return title[:200], artist[:160], album[:200], genre[:80], duration, cover_bytes, cover_ext


@app.post("/api/admin/songs/bulk")
@admin_required
def add_songs_bulk():
    files = request.files.getlist("audio_files")
    category_override = (request.form.get("category") or "").strip()
    if not files:
        return jsonify(error="ابتدا یک یا چند فایل آهنگ انتخاب کن."), 400
    if len(files) > 200:
        return jsonify(error="در هر بار حداکثر ۲۰۰ آهنگ انتخاب کن."), 400

    added, failed = [], []
    with db() as con:
        for audio in files:
            original = secure_filename(audio.filename or "")
            ext = Path(original).suffix.lower()
            if not original or ext not in AUDIO_EXTENSIONS:
                failed.append({"file": audio.filename or "بدون نام", "error": "قالب پشتیبانی نمی‌شود"})
                continue
            song_id = uuid.uuid4().hex
            audio_name = f"{song_id}{ext}"
            audio_path = MEDIA / audio_name
            try:
                audio.save(audio_path)
                title, artist, album, genre, duration, cover_bytes, cover_ext = read_audio_metadata(audio_path, original)
                cover_name = ""
                if cover_bytes:
                    cover_name = f"{song_id}{cover_ext}"
                    (MEDIA / cover_name).write_bytes(cover_bytes)
                category = category_override or genre
                con.execute("""
                    INSERT INTO songs(id,title,artist,category,album,audio_file,cover_file,published,duration)
                    VALUES(?,?,?,?,?,?,?,0,?)
                """, (song_id, title or Path(original).stem, artist or "ناشناخته", category, album,
                      audio_name, cover_name, duration))
                if category:
                    con.execute("INSERT OR IGNORE INTO categories(name) VALUES(?)", (category,))
                added.append({"id": song_id, "title": title, "artist": artist, "file": audio.filename})
            except Exception as exc:
                audio_path.unlink(missing_ok=True)
                app.logger.exception("Bulk song import failed: %s", audio.filename)
                failed.append({"file": audio.filename or "بدون نام", "error": str(exc)[:160]})
    return jsonify(ok=bool(added), added=len(added), failed=failed, songs=added,
                   message=f"{len(added)} آهنگ یک‌جا وارد شد؛ برای نمایش در برنامه انتشار را بزن."), (201 if added else 400)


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


@app.get("/api/admin/settings")
@admin_required
def admin_settings():
    with db() as con:
        filename = get_setting(con, "intro_file", "")
        return jsonify(
            introEnabled=get_setting(con, "intro_enabled", "1") == "1",
            introMuted=get_setting(con, "intro_muted", "0") == "1",
            introVolume=max(0, min(100, int(get_setting(con, "intro_volume", "75")))),
            introFullscreen=get_setting(con, "intro_fullscreen", "1") == "1",
            introVersion=int(get_setting(con, "intro_version", "1")),
            introFile=filename,
            introUrl=f"/media/{filename}" if filename else ""
        )


@app.post("/api/admin/settings")
@admin_required
def update_admin_settings():
    data = request.get_json(silent=True) or request.form
    def as_bool(value, default):
        if isinstance(value, bool):
            return value
        if value is None:
            return default
        return str(value).strip().lower() in ("1", "true", "yes", "on")
    enabled = as_bool(data.get("introEnabled"), True)
    muted = as_bool(data.get("introMuted"), False)
    fullscreen = as_bool(data.get("introFullscreen"), True)
    try:
        volume = max(0, min(100, int(data.get("introVolume", 75))))
    except (TypeError, ValueError):
        return jsonify(error="میزان صدای ویدیو معتبر نیست."), 400
    with db() as con:
        set_setting(con, "intro_enabled", "1" if enabled else "0")
        set_setting(con, "intro_muted", "1" if muted else "0")
        set_setting(con, "intro_volume", volume)
        set_setting(con, "intro_fullscreen", "1" if fullscreen else "0")
        version = int(get_setting(con, "intro_version", "1"))
    return jsonify(ok=True, introVersion=version, message="تنظیمات ویدیوی آغازین ذخیره شد.")


@app.post("/api/admin/intro")
@admin_required
def upload_intro():
    video = request.files.get("video")
    if not video or not video.filename:
        return jsonify(error="فایل ویدیوی آغازین را انتخاب کن."), 400
    ext = Path(video.filename).suffix.lower()
    if ext not in VIDEO_EXTENSIONS:
        return jsonify(error="فقط فایل MP4 یا WebM پذیرفته می‌شود."), 400
    filename = f"intro_{uuid.uuid4().hex}{ext}"
    destination = MEDIA / filename
    video.save(destination)
    with db() as con:
        old = get_setting(con, "intro_file", "")
        set_setting(con, "intro_file", filename)
        set_setting(con, "intro_enabled", "1")
        version = int(get_setting(con, "intro_version", "1")) + 1
        set_setting(con, "intro_version", version)
    if old and old != filename:
        try:
            (MEDIA / old).unlink(missing_ok=True)
        except OSError:
            app.logger.exception("Could not remove old intro video")
    return jsonify(ok=True, introVersion=version, introUrl=f"/media/{filename}", message="ویدیوی آغازین بارگذاری شد. تنظیمات را ذخیره و فهرست را منتشر کن.")


@app.get("/health")
def health():
    return jsonify(ok=True)


if __name__ == "__main__":
    app.run(host=os.environ.get("HOST", "127.0.0.1"),
            port=int(os.environ.get("PORT", "5000")),
            debug=False)
