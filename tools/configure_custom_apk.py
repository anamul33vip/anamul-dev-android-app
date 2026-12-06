#!/usr/bin/env python3
"""Configure native Android resources for one custom ANAMUL DEV APK build.

Run from the Android repository root: python3 tools/configure_custom_apk.py job.json
Passcode contract: PBKDF2-HMAC-SHA256, 210000 iterations, 256-bit output;
passcodeSalt is at least 16 bytes and passcodeHash is exactly 32 bytes, both hex.
"""

from __future__ import annotations

import base64
import binascii
import html
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile
import unicodedata

from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
VALUES = ROOT / "app/src/main/res/values"
MIPMAPS = ROOT / "app/src/main/res"
CUSTOM_TILE = ROOT / "app/src/main/res/drawable/ic_custom_tile.xml"
PBKDF2_ITERATIONS = 210_000

# Paths are the ten vetted website presets, in styleId order (1 through 10).
STYLES = {
    1: ("Shield", "M12 2 20 5v6c0 5-3.4 8.5-8 11-4.6-2.5-8-6-8-11V5z"),
    2: ("Bolt", "M13 2 4 14h6l-1 8 11-14h-6z"),
    3: ("Lock", "M6 10V8a6 6 0 0 1 12 0v2h1a2 2 0 0 1 2 2v8H3v-8a2 2 0 0 1 2-2zm2 0h8V8a4 4 0 0 0-8 0z"),
    4: ("Signal", "M2 8.8a15 15 0 0 1 20 0L12 20.5zm4.2 4a8.5 8.5 0 0 1 11.6 0L12 18z"),
    5: ("Star", "m12 2 2.9 6 6.6 1-4.8 4.7 1.1 6.6L12 17l-5.8 3.3 1.1-6.6L2.5 9l6.6-1z"),
    6: ("Globe", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm0 2c1.2 1.5 2 4.1 2 7h-4c0-2.9.8-5.5 2-7zm-7.8 7a8 8 0 0 1 4.7-6c-.8 1.6-1.2 3.7-1.3 6zm3.4 2c.1 2.3.6 4.4 1.3 6a8 8 0 0 1-4.7-6zm4.4 7c-1.2-1.5-2-4.1-2-7h4c0 2.9-.8 5.5-2 7zm3.1-9c-.1-2.3-.6-4.4-1.3-6a8 8 0 0 1 4.7 6zm-1.3 8c.8-1.6 1.2-4.4 1.3-6h3.4a8 8 0 0 1-4.7 6z"),
    7: ("Heart", "M12 21s-8-4.7-8-11.1C4 5.1 8.5 3 12 7c3.5-4 8-1.9 8 2.9C20 16.3 12 21 12 21z"),
    8: ("Cloud", "M19.5 10a7.5 7.5 0 0 0-14.7-1.9A5.5 5.5 0 0 0 5.5 19h13a4.5 4.5 0 0 0 1-9z"),
    9: ("Flame", "M12 22a7 7 0 0 0 7-7c0-4-3-6-4-10-1.5 1.5-2 3-2 4.5C10 7 10 4 10 2 5 6 5 9 6 13c-3 1.5-1 9 6 9zm0-3a3.5 3.5 0 0 1-3.5-3.5c0-1.2.5-2.2 1.5-3 0 1.5 1 2.5 2 2.5s2-1.5 2-3c1 1 1.5 2 1.5 3.5A3.5 3.5 0 0 1 12 19z"),
    10: ("Rocket", "M14 3c2-2 6-2 7-2-.1 2-1 5-3 7l-3 3-5-5zm-1 9 3 3-5 5-6-6 5-5zm-8 2-2 7 7-2zm9 6-2 3 7-1 2-5z"),
}
PACKAGE_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+$")
JOB_ID_RE = re.compile(r"^[A-Za-z0-9._-]{1,128}$")
HEX_RE = re.compile(r"^(?:[0-9a-fA-F]{2})+$")
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def fail(message: str) -> None:
    raise ValueError(message)


def xml_text(value: str) -> str:
    return html.escape(value, quote=False)


def validate_job(job: object) -> dict:
    if not isinstance(job, dict):
        fail("Job JSON must be an object.")
    job_id = job.get("id")
    if not isinstance(job_id, str) or not JOB_ID_RE.fullmatch(job_id):
        fail("id must be 1-128 ASCII letters, digits, dot, underscore, or hyphen.")
    app_name = job.get("appName", "ANAMUL DEV")
    if not isinstance(app_name, str) or not (1 <= len(app_name) <= 24):
        fail("appName must contain 1-24 Unicode characters.")
    if not app_name.strip() or any(unicodedata.category(ch) == "Cc" for ch in app_name):
        fail("appName must not be blank or contain control characters.")
    package = job.get("packageName", "com.anamuldev.app")
    if not isinstance(package, str) or len(package) > 255 or not PACKAGE_RE.fullmatch(package):
        fail("packageName must be a valid dotted Android application ID.")
    style = job.get("styleId", 1)
    if isinstance(style, bool) or not isinstance(style, int) or style not in STYLES:
        fail("styleId must be an integer from 1 through 10.")

    salt = job.get("passcodeSalt") or None
    digest = job.get("passcodeHash") or None
    if (salt is None) != (digest is None):
        fail("passcodeSalt and passcodeHash must either both be present or both be absent.")
    enabled = salt is not None
    if enabled:
        if not isinstance(salt, str) or not HEX_RE.fullmatch(salt) or len(salt) < 32:
            fail("passcodeSalt must be hex for at least 16 bytes.")
        if not isinstance(digest, str) or not HEX_RE.fullmatch(digest) or len(digest) != 64:
            fail("passcodeHash must be hex for exactly 32 bytes (PBKDF2-SHA256 output).")
        salt = salt.lower()
        digest = digest.lower()

    icon = job.get("iconBase64")
    if icon == "":
        icon = None
    if icon is not None:
        if not isinstance(icon, str) or len(icon) > 2_000_000:
            fail("iconBase64 must be a base64-encoded 256x256 PNG (maximum 2 MB encoded).")
        try:
            icon_bytes = base64.b64decode(icon, validate=True)
        except (binascii.Error, ValueError) as exc:
            fail(f"iconBase64 is not valid base64: {exc}")
        try:
            from io import BytesIO
            image = Image.open(BytesIO(icon_bytes))
            image.load()
            if image.format != "PNG" or image.size != (256, 256):
                fail("iconBase64 must decode to a square 256x256 PNG.")
            icon_image = image.convert("RGBA")
        except (OSError, ValueError) as exc:
            fail(f"iconBase64 is not a valid PNG image: {exc}")
    else:
        icon_image = None

    return {
        "id": job_id,
        "app_name": app_name,
        "package": package,
        "style": style,
        "salt": salt or "",
        "digest": digest or "",
        "enabled": enabled,
        "icon": icon_image,
    }


def atomic_bytes(path: Path, content: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=path.name + ".", dir=str(path.parent))
    try:
        with os.fdopen(fd, "wb") as out:
            out.write(content)
        os.replace(tmp_name, path)
    except Exception:
        try:
            os.unlink(tmp_name)
        except FileNotFoundError:
            pass
        raise


def atomic_text(path: Path, content: str) -> None:
    atomic_bytes(path, content.encode("utf-8"))


def write_icons(icon: Image.Image | None) -> None:
    if icon is None:
        for density in DENSITIES:
            shutil.copyfile(ROOT / f"tools/default_launcher_icons/{density}.png",
                            MIPMAPS / f"mipmap-{density}/ic_launcher.png")
        adaptive = MIPMAPS / "mipmap-anydpi-v26/ic_launcher.xml"
        adaptive.unlink(missing_ok=True)
        foreground = ROOT / "app/src/main/res/drawable-nodpi/custom_launcher_foreground.png"
        foreground.unlink(missing_ok=True)
        return

    for density, size in DENSITIES.items():
        rendered = ImageOps.fit(icon, (size, size), method=Image.Resampling.LANCZOS)
        import io
        output = io.BytesIO()
        rendered.save(output, format="PNG", optimize=False, compress_level=9)
        atomic_bytes(MIPMAPS / f"mipmap-{density}/ic_launcher.png", output.getvalue())

    # Keep the foreground artwork within the adaptive-icon safe zone.
    canvas = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
    foreground_art = ImageOps.contain(icon, (288, 288), method=Image.Resampling.LANCZOS)
    canvas.alpha_composite(foreground_art, ((432 - foreground_art.width) // 2,
                                           (432 - foreground_art.height) // 2))
    import io
    output = io.BytesIO()
    canvas.save(output, format="PNG", optimize=False, compress_level=9)
    atomic_bytes(ROOT / "app/src/main/res/drawable-nodpi/custom_launcher_foreground.png", output.getvalue())
    atomic_text(MIPMAPS / "mipmap-anydpi-v26/ic_launcher.xml", '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/custom_launcher_background" />
    <foreground android:drawable="@drawable/custom_launcher_foreground" />
</adaptive-icon>
''')


def configure(job: dict) -> None:
    VALUES.mkdir(parents=True, exist_ok=True)
    _, path_data = STYLES[job["style"]]
    xml = f'''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="custom_app_name">{xml_text(job["app_name"])}</string>
    <string name="custom_package_name" translatable="false">{job["package"]}</string>
    <string name="custom_job_id" translatable="false">{xml_text(job["id"])}</string>
    <string name="custom_passcode_salt" translatable="false">{job["salt"]}</string>
    <string name="custom_passcode_hash" translatable="false">{job["digest"]}</string>
    <bool name="custom_passcode_enabled">{'true' if job['enabled'] else 'false'}</bool>
    <integer name="custom_pbkdf2_iterations">{PBKDF2_ITERATIONS}</integer>
</resources>
'''
    tile = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:fillColor="#FFFFFFFF" android:pathData="{path_data}" />
</vector>
'''
    atomic_text(VALUES / "custom_apk.xml", xml)
    atomic_text(CUSTOM_TILE, tile)
    write_icons(job["icon"])


def main() -> int:
    if len(sys.argv) != 2:
        print("Usage: python3 tools/configure_custom_apk.py job.json", file=sys.stderr)
        return 2
    job_file = Path(sys.argv[1]).resolve()
    try:
        with job_file.open("r", encoding="utf-8") as source:
            payload = json.load(source)
        if isinstance(payload, dict) and isinstance(payload.get("job"), dict):
            payload = payload["job"]
        job = validate_job(payload)
        configure(job)
    except (OSError, json.JSONDecodeError, ValueError) as exc:
        print(f"Custom APK configuration failed: {exc}", file=sys.stderr)
        return 1
    print("Configured custom APK resources.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
