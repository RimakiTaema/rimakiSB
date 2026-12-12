---
name: rimakisb-catalog-automation
description: Automate adding, updating, and removing audio files in a RimakiSB sound provider catalog using api-spec/tools/. Use when setting up folder-watch syncing, duration probing, or automated static-host publishing for RimakiSB.
---

# RimakiSB Catalog Automation Skill

Read [../../../api-spec/AUTOMATED-SOUND-ADDING.md](../../../api-spec/AUTOMATED-SOUND-ADDING.md) for full details.

## Tools

All scripts require Python 3.8+ (stdlib only; `ffprobe` or `mutagen` optional for MP3/OGG duration probing):

- `api-spec/tools/make_provider.py` — scaffolds `rimakisb/manifest.json`, `rimakisb/sounds.json`, and `files/` (supports `--auth-type`, `--auth-header`, `--auth-hint`).
- `api-spec/tools/add_sound.py` — copies a single audio file into `files/` and appends an entry to `rimakisb/sounds.json` without duplicating existing `/files/<name>` URLs.
- `api-spec/tools/sync_catalog.py` — reconciles `files/` with `rimakisb/sounds.json`, preserving custom fields (`thumbnail`, edited `title`/`uploader`) on existing entries and removing entries whose files were deleted.

## Common Commands

```bash
# 1. Create provider
python3 api-spec/tools/make_provider.py ~/my-provider --name "My Sounds"

# 2. Add one sound with explicit metadata
python3 api-spec/tools/add_sound.py ~/clip.mp3 --provider ~/my-provider --title "My Clip" --duration 4

# 3. Sync an entire directory once
python3 api-spec/tools/sync_catalog.py --provider ~/my-provider

# 4. Watch continuously and publish on changes
python3 api-spec/tools/sync_catalog.py --provider ~/my-provider --watch --deploy-cmd "rsync -av --delete ~/my-provider/ server:/var/www/sounds/"
```

## Safety Rules

- Catalog JSON writes use temp-file + `os.replace()` so RimakiSB clients never read partial JSON.
- Filenames are URL-quoted (`my clip.mp3` → `/files/my%20clip.mp3`).
- Supported extensions in `catalog_lib.py`: `.mp3`, `.ogg`, `.oga`, `.wav`, `.flac`, `.m4a`, `.aac`, `.opus`, `.webm`.
