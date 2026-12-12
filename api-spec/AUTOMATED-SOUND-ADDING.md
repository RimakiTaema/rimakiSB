# Automating sound adding for a RimakiSB provider

How to create an **automated sound-adding system** for your hosted provider:
drop audio files into a folder and the catalog (`rimakisb/sounds.json`)
updates itself — no hand-editing JSON. The tools live in
[`tools/`](tools/) and need only Python 3.8+ (standard library; `ffprobe` or
`mutagen` are optional extras for duration probing).

## The system at a glance

```
   audio files ──►  files/  ──►  sync_catalog.py --watch  ──►  rimakisb/sounds.json
                        ▲                │
                        │                └── optional: --deploy-cmd "rsync …"
                   you drop files in               │
                                                   ▼
                                        your static host ──► RimakiSB clients
                                      (provider detected automatically in-game)
```

| Piece | What it does |
|-------|--------------|
| `tools/make_provider.py` | Creates a provider folder (`rimakisb/manifest.json`, empty `sounds.json`, `files/`) |
| `tools/add_sound.py` | Adds **one** sound: copies the file into `files/` and appends it to the catalog (title/uploader/duration/thumbnail flags) |
| `tools/sync_catalog.py` | **The automation:** scans `files/`, adds new sounds, removes entries whose files were deleted. `--watch` makes it run forever; `--deploy-cmd` publishes after each change |
| `tools/catalog_lib.py` | Shared helpers (atomic JSON writes, duration probing, title cleanup) |

## Step 1 — Create the provider folder

```bash
python3 tools/make_provider.py ~/my-provider --name "My Sounds"
# created rimakisb/manifest.json
# created rimakisb/sounds.json (empty)
# provider ready: /Users/you/my-provider
```

## Step 2 — Add sounds

**One at a time** (with full control over metadata):

```bash
python3 tools/add_sound.py ~/Music/rainy-window.mp3 --provider ~/my-provider \
    --title "Rainy Window Lofi" --uploader "My Sounds"
# added: Rainy Window Lofi (187s) -> /files/rainy-window.mp3
```

**In bulk** — drop files into `files/` and sync:

```bash
cp ~/Music/*.mp3 ~/my-provider/files/
python3 tools/sync_catalog.py --provider ~/my-provider
# added: Rainy Window Lofi (187s) -> /files/rainy-window.mp3
# added: Sunny Drive Beat (185s) -> /files/sunny-drive.mp3
# catalog updated: 2 sound(s) -> rimakisb/sounds.json
```

Titles come from the file name, cleaned up: `second_wind.wav` →
`Second Wind`, `rainy-window_lofi.mp3` → `Rainy Window Lofi`. Deleting a file
from `files/` and re-syncing removes its catalog entry. Entries you edited
by hand (custom `thumbnail`, corrected title, …) are **preserved** by sync —
only new files get auto-generated entries, and only missing files' entries
are dropped.

## Step 3 — Make it fully automatic (watch mode)

```bash
python3 tools/sync_catalog.py --provider ~/my-provider --watch
# watching /Users/you/my-provider/files — drop audio files in to add them (Ctrl+C to stop)
```

From now on, anything copied into `files/` appears in the catalog within a
couple of seconds. Options:

- `--interval 5` — poll every 5 seconds instead of 2.
- `--deploy-cmd "…"` — run a publish command after every change, e.g.
  `rsync -av --delete ~/my-provider/ server:/var/www/sounds/`
  (or `scp`, Netlify CLI deploy, … — anything that uploads the folder).

Leave it running in a terminal/tmux, or in the background:
`nohup python3 tools/sync_catalog.py --provider ~/my-provider --watch >watch.log 2>&1 &`

No-watch alternative (cron, every 5 minutes):

```cron
*/5 * * * * cd ~/my-provider && python3 /path/to/api-spec/tools/sync_catalog.py --provider ~/my-provider
```

## How it works

- **Duration probing**, in order: `ffprobe` (from ffmpeg) → `mutagen`
  (`pip install mutagen`) → Python's built-in `wave` module (WAV only) → `0`.
  Install ffmpeg (`brew install ffmpeg`) or mutagen if your MP3/OGG durations
  come out as `0`. `add_sound.py --duration 187` always overrides.
- **No duplicates:** a sound is identified by its `/files/<name>` URL.
  Adding the same file twice is skipped; a *different* file with the same
  name is rejected with an explanation (rename it first).
- **Safe writes:** JSON is written to a temp file and atomically renamed, so
  a client fetching mid-update never sees a half-written catalog.
- **URL encoding:** file names are URL-quoted (`my song.mp3` →
  `/files/my%20song.mp3`), so spaces in names are fine.
- **Relative URLs:** catalog entries use `/files/…`, which the client
  resolves against your provider base (see [README §2](README.md)).

## Verified example

Tested end-to-end with generated WAVs:

```
$ add_sound.py incoming/first-light.wav --title "First Light" --uploader "Auto Sounds"
added: First Light (1s) -> /files/first-light.wav
$ cp incoming/second_wind.wav files/ && sync_catalog.py
added: Second Wind (3s) -> /files/second_wind.wav
$ sync_catalog.py --watch &   # then drop third-piece.wav into files/
change detected, catalog updated        → "Third Piece" appears on its own
```

## Troubleshooting

| Symptom | Fix |
|---------|-----|
| `duration: 0` for MP3/OGG | Install `ffprobe` (ffmpeg) or `pip install mutagen`, or pass `--duration` |
| "already exists in files/" | A different file with that name is already there — rename yours |
| Replaced a file (same name), catalog unchanged | Sync keys on the URL; re-probing only happens for new URLs. Rename the file, or edit/delete its entry in `sounds.json` and sync |
| Catalog empty in-game but files exist | Run sync once (watch only reacts to changes after start — it does an initial sync), and check the provider URL points at the folder root |
| In-game says "not a RimakiSB provider" | Serve the folder so `rimakisb/manifest.json` is reachable (see [README §1](README.md)) |

## Publishing checklist

1. `make_provider.py` (once) → 2. add/sync/watch → 3. serve the provider
folder over HTTP(S) → 4. in-game: Settings → Library → Sources… → paste the
URL → the provider is verified and its sounds show up in Add Sound → Browse.
