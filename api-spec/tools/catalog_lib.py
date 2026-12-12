#!/usr/bin/env python3
"""Shared helpers for the RimakiSB provider automation tools.

Used by add_sound.py, sync_catalog.py and make_provider.py.
See AUTOMATED-SOUND-ADDING.md in the parent api-spec/ folder.
"""
import json
import os
import re
import shutil
import subprocess
import tempfile
import wave
from urllib.parse import quote

AUDIO_EXTS = {".mp3", ".ogg", ".oga", ".wav", ".flac", ".m4a", ".aac", ".opus", ".webm"}
DEFAULT_NAME = "My Sounds"


def provider_paths(provider_dir):
    return {
        "manifest": os.path.join(provider_dir, "rimakisb", "manifest.json"),
        "catalog": os.path.join(provider_dir, "rimakisb", "sounds.json"),
        "files": os.path.join(provider_dir, "files"),
    }


def _load_json(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def save_json_atomic(path, data):
    """Write JSON via a temp file + rename, so a fetch never sees half a file."""
    directory = os.path.dirname(path)
    os.makedirs(directory, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=directory, suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
            f.write("\n")
        os.replace(tmp, path)
    except BaseException:
        if os.path.exists(tmp):
            os.remove(tmp)
        raise


def load_manifest(provider_dir):
    data = _load_json(provider_paths(provider_dir)["manifest"])
    return data if isinstance(data, dict) else {}


def save_manifest(provider_dir, manifest):
    save_json_atomic(provider_paths(provider_dir)["manifest"], manifest)


def default_manifest(name, auth_type="none", auth_header="", auth_hint=""):
    manifest = {
        "rimakisb": True,
        "provider": "rimakisb",
        "name": name,
        "version": "1.1" if auth_type and auth_type != "none" else "1.0",
        "sounds": "/rimakisb/sounds.json",
    }
    if auth_type and auth_type != "none":
        default_hdr = "X-API-Key" if auth_type == "api_key" else "Authorization"
        auth = {
            "required": True,
            "type": auth_type,
            "header": auth_header or default_hdr,
        }
        if auth_hint:
            auth["hint"] = auth_hint
        manifest["auth"] = auth
    return manifest


def load_catalog(provider_dir):
    data = _load_json(provider_paths(provider_dir)["catalog"])
    if isinstance(data, dict):
        sounds = data.get("sounds") or data.get("results") or []
    elif isinstance(data, list):
        sounds = data
    else:
        sounds = []
    return [s for s in sounds if isinstance(s, dict)]


def save_catalog(provider_dir, sounds):
    save_json_atomic(provider_paths(provider_dir)["catalog"], {"sounds": sounds})


def entry_url(filename):
    return "/files/" + quote(filename)


def clean_title(filename):
    """'rainy-window_lofi.mp3' -> 'Rainy Window Lofi'"""
    stem = os.path.splitext(os.path.basename(filename))[0]
    stem = re.sub(r"[-_]+", " ", stem)
    stem = re.sub(r"\s+", " ", stem).strip()
    return stem.title() if stem else "Untitled"


def probe_duration(path):
    """Best-effort duration in whole seconds: ffprobe -> mutagen -> stdlib WAV -> 0."""
    ffprobe = shutil.which("ffprobe")
    if ffprobe:
        try:
            result = subprocess.run(
                [ffprobe, "-v", "error", "-show_entries", "format=duration",
                 "-of", "default=noprint_wrappers=1:nokey=1", path],
                capture_output=True, text=True, timeout=20,
            )
            return int(round(float(result.stdout.strip())))
        except Exception:
            pass
    try:
        from mutagen.media import AudioFile

        audio = AudioFile(path)
        if audio is not None and audio.info is not None and audio.info.length:
            return int(round(audio.info.length))
    except Exception:
        pass
    if path.lower().endswith(".wav"):
        try:
            with wave.open(path, "rb") as wav:
                rate = wav.getframerate()
                if rate:
                    return int(round(wav.getnframes() / float(rate)))
        except Exception:
            pass
    return 0


def list_audio_files(files_dir):
    if not os.path.isdir(files_dir):
        return []
    names = []
    for name in sorted(os.listdir(files_dir)):
        path = os.path.join(files_dir, name)
        if os.path.isfile(path) and os.path.splitext(name)[1].lower() in AUDIO_EXTS:
            names.append(name)
    return names
