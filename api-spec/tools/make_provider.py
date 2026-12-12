#!/usr/bin/env python3
"""Scaffold a new RimakiSB sound provider folder.

Creates:
  <folder>/rimakisb/manifest.json   (provider identity, see api-spec §1)
  <folder>/rimakisb/sounds.json     (empty catalog, see api-spec §2)
  <folder>/files/                   (drop audio files here)

Existing files are kept untouched. Then add sounds with add_sound.py or
sync_catalog.py (see AUTOMATED-SOUND-ADDING.md).

Example:
  python3 make_provider.py ~/my-provider --name "My Sounds"
"""
import argparse
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from catalog_lib import (  # noqa: E402
    default_manifest, load_manifest, provider_paths, save_catalog, save_manifest,
)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Create a RimakiSB provider folder.")
    parser.add_argument("folder", nargs="?", default=".",
                        help="Provider folder to create/use (default: current folder)")
    parser.add_argument("--name", default="My Sounds",
                        help="Provider display name (default: 'My Sounds')")
    parser.add_argument("--auth-type", choices=["none", "bearer", "api_key", "basic"], default="none",
                        help="Optional authentication scheme for manifest.json (default: none)")
    parser.add_argument("--auth-header", default="",
                        help="Optional HTTP header name when --auth-type is set")
    parser.add_argument("--auth-hint", default="",
                        help="Optional in-game prompt hint when --auth-type is set")
    args = parser.parse_args(argv)

    provider = os.path.abspath(args.folder)
    paths = provider_paths(provider)
    os.makedirs(paths["files"], exist_ok=True)
    os.makedirs(os.path.dirname(paths["manifest"]), exist_ok=True)

    if load_manifest(provider):
        print(f"kept existing {os.path.relpath(paths['manifest'], provider)}")
    else:
        save_manifest(provider, default_manifest(args.name, args.auth_type, args.auth_header, args.auth_hint))
        print(f"created {os.path.relpath(paths['manifest'], provider)}")

    if os.path.exists(paths["catalog"]):
        print(f"kept existing {os.path.relpath(paths['catalog'], provider)}")
    else:
        save_catalog(provider, [])
        print(f"created {os.path.relpath(paths['catalog'], provider)} (empty)")

    print(f"provider ready: {provider}")
    print("next steps:")
    print(f"  python3 add_sound.py <audio-file> --provider \"{provider}\"")
    print(f"  python3 sync_catalog.py --provider \"{provider}\" --watch   # automatic adding")
    print("then serve the folder and add its URL in Settings -> Library -> Sources…")
    return 0


if __name__ == "__main__":
    sys.exit(main())
