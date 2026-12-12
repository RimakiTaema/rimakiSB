#!/usr/bin/env python3
"""Add a single sound to a RimakiSB provider catalog.

Copies the audio file into the provider's files/ folder and appends it to
rimakisb/sounds.json (creating the manifest too if the provider is new).
Duplicates (same file name / URL) are skipped.

Examples:
  python3 add_sound.py ~/Music/rainy-window.mp3 --provider ~/my-provider
  python3 add_sound.py song.ogg --title "Song (Live)" --uploader "My Sounds"
"""
import argparse
import os
import shutil
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from catalog_lib import (  # noqa: E402
    AUDIO_EXTS, DEFAULT_NAME, clean_title, default_manifest, entry_url,
    load_catalog, load_manifest, probe_duration, provider_paths,
    save_catalog, save_manifest,
)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Add one sound to a RimakiSB provider.")
    parser.add_argument("audio", help="Audio file to add (mp3/ogg/wav/flac/...)")
    parser.add_argument("--provider", default=".",
                        help="Provider folder (default: current folder)")
    parser.add_argument("--title", help="Title (default: cleaned-up file name)")
    parser.add_argument("--uploader",
                        help="Uploader name (default: provider/manifest name)")
    parser.add_argument("--duration", type=float,
                        help="Duration in seconds (default: probed from the file)")
    parser.add_argument("--thumbnail", help="Optional thumbnail URL")
    args = parser.parse_args(argv)

    src = os.path.abspath(args.audio)
    if not os.path.isfile(src):
        sys.exit(f"error: no such file: {args.audio}")
    ext = os.path.splitext(src)[1].lower()
    if ext not in AUDIO_EXTS:
        sys.exit(f"error: unsupported audio extension: {ext} "
                 f"(supported: {', '.join(sorted(AUDIO_EXTS))})")

    provider = os.path.abspath(args.provider)
    paths = provider_paths(provider)
    os.makedirs(paths["files"], exist_ok=True)

    filename = os.path.basename(src)
    dest = os.path.join(paths["files"], filename)
    if os.path.abspath(dest) != src:
        if os.path.exists(dest):
            sys.exit(f"error: '{filename}' already exists in files/ — rename the "
                     "source file to add a different sound with the same name")
        shutil.copy2(src, dest)

    url = entry_url(filename)
    sounds = load_catalog(provider)
    if any(s.get("url") == url for s in sounds):
        print(f"already in catalog, skipped: {filename}")
        return 0

    manifest = load_manifest(provider)
    if not manifest:
        manifest = default_manifest(args.uploader or DEFAULT_NAME)
        save_manifest(provider, manifest)
        print(f"created {os.path.relpath(paths['manifest'], provider)}")

    entry = {
        "title": args.title or clean_title(filename),
        "uploader": args.uploader or manifest.get("name") or DEFAULT_NAME,
        "duration": int(round(args.duration)) if args.duration is not None
        else probe_duration(dest),
        "url": url,
    }
    if args.thumbnail:
        entry["thumbnail"] = args.thumbnail

    sounds.append(entry)
    save_catalog(provider, sounds)
    print(f"added: {entry['title']} ({entry['duration']}s) -> {url}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
