# RimakiSB API Examples

Ready-to-use manifests, categorized example sound lists, and a local mock server
for testing RimakiSB's Hosted Provider API (v1 & v1.1).

## Files

- [`manifest.json`](manifest.json) — Minimal public provider manifest (v1)
- [`auth-manifest.json`](auth-manifest.json) — Bearer-token authenticated manifest (v1.1)
- [`api-key-manifest.json`](api-key-manifest.json) — `X-API-Key` authenticated manifest (v1.1)
- [`sounds.json`](sounds.json) — Basic 3-track example catalog
- [`lists/memes-and-sfx.json`](lists/memes-and-sfx.json) — Short SFX and meme clips catalog
- [`lists/ambient-and-music.json`](lists/ambient-and-music.json) — Ambient soundscapes and longer music tracks
- [`lists/stream-alerts.json`](lists/stream-alerts.json) — Notification chimes and alert stingers
- [`lists/authenticated-private.json`](lists/authenticated-private.json) — Private/team catalog example
- [`auth-server.py`](auth-server.py) — Local Python 3 test provider server (supports `none`, `bearer`, `api-key`, `basic`)

## Quick local test (with auth)

Start a local Bearer-authenticated test server on port `8080`:

```bash
python3 api-spec/examples/auth-server.py \
  --port 8080 \
  --auth bearer \
  --token dev-secret-123 \
  --catalog api-spec/examples/lists/memes-and-sfx.json
```

Then in Minecraft:
1. Open **Settings → Library → Sources…**
2. Enter URL `http://127.0.0.1:8080`
3. Click **Add source** — RimakiSB detects `auth.type: "bearer"` and prompts for your token
4. Enter `dev-secret-123` in the token box and click **Add source**
5. Open **+ Add Sound** and pick the provider in the source dropdown — all sounds from `memes-and-sfx.json` appear and play/download with generated test WAVs!
