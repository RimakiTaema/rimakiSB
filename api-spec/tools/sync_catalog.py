#!/usr/bin/env python3
"""Sync a RimakiSB provider catalog with its files/ folder.

- New audio files in files/ are added automatically (title from the file
  name, duration probed, uploader = manifest name).
- Catalog entries whose file was deleted are removed.
- Existing entries keep custom fields (thumbnail, hand-edited titles, ...).

Run once, or with --watch for fully automatic adding. With --deploy-cmd a
publish command (e.g. rsync) runs after every change while watching.

Examples:
  python3 sync_catalog.py --provider ~/my-provider
  python3 sync_catalog.py --provider ~/my-provider --watch
  python3 sync_catalog.py --provider ~/my-provider --watch \
      --deploy-cmd "rsync -av --delete ~/my-provider/ server:/var/www/sounds/"
"""
import argparse
import os
import shlex
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from catalog_lib import (  # noqa: E402
    DEFAULT_NAME, clean_title, entry_url, list_audio_files, load_catalog,
    load_manifest, probe_duration, provider_paths, save_catalog,
)


def build_catalog(provider, quiet=False):
    """Bring sounds.json in line with files/. Returns True if anything changed."""
    paths = provider_paths(provider)
    os.makedirs(paths["files"], exist_ok=True)
    uploader = load_manifest(provider).get("name") or DEFAULT_NAME

    present = {entry_url(name) for name in list_audio_files(paths["files"])}
    sounds = load_catalog(provider)
    kept = [s for s in sounds if s.get("url") in present]
    removed = [s for s in sounds if s.get("url") not in present]
    known = {s.get("url") for s in kept}

    added = []
    for name in list_audio_files(paths["files"]):
        url = entry_url(name)
        if url in known:
            continue
        entry = {
            "title": clean_title(name),
            "uploader": uploader,
            "duration": probe_duration(os.path.join(paths["files"], name)),
            "url": url,
        }
        kept.append(entry)
        added.append(entry)

    changed = bool(added or removed)
    if changed:
        save_catalog(provider, kept)

    if not quiet:
        for entry in added:
            print(f"added: {entry['title']} ({entry['duration']}s) -> {entry['url']}")
        for entry in removed:
            print(f"removed (file gone): {entry.get('title', entry.get('url'))}")
        if changed:
            print(f"catalog updated: {len(kept)} sound(s) "
                  f"-> {os.path.relpath(paths['catalog'], provider)}")
        else:
            print("catalog already up to date")
    return changed


def run_deploy(command, provider):
    print(f"deploy: {command}")
    result = subprocess.run(shlex.split(command), cwd=provider)
    print(f"deploy finished (exit {result.returncode})")


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Sync a RimakiSB provider catalog with its files/ folder.")
    parser.add_argument("--provider", default=".",
                        help="Provider folder (default: current folder)")
    parser.add_argument("--watch", action="store_true",
                        help="Keep watching files/ and add new sounds automatically")
    parser.add_argument("--interval", type=float, default=2.0,
                        help="Watch polling interval in seconds (default: 2)")
    parser.add_argument("--deploy-cmd",
                        help="Command to run after each catalog change (watch mode)")
    args = parser.parse_args(argv)
    sys.stdout.reconfigure(line_buffering=True)  # live logs in --watch mode

    provider = os.path.abspath(args.provider)
    if not args.watch:
        return 0 if build_catalog(provider) is not None else 1

    print(f"watching {os.path.join(provider, 'files')} — "
          "drop audio files in to add them (Ctrl+C to stop)")
    try:
        build_catalog(provider)
        while True:
            time.sleep(args.interval)
            try:
                if build_catalog(provider, quiet=True):
                    print("change detected, catalog updated")
                    if args.deploy_cmd:
                        run_deploy(args.deploy_cmd, provider)
            except Exception as e:  # keep watching even if one cycle fails
                print(f"error during sync: {e}", file=sys.stderr)
    except KeyboardInterrupt:
        print("\nstopped")
    return 0


if __name__ == "__main__":
    sys.exit(main())
