---
name: rimakisb-provider
description: Build, authenticate, serve, and validate a RimakiSB Hosted Sound Provider (API v1 and v1.1). Use when an agent needs to create a manifest.json, sounds.json catalog, configure Bearer/API-Key/Basic authentication, or test a provider against RimakiSB.
---

# RimakiSB Hosted Sound Provider Skill

Read [../../../api-spec/README.md](../../../api-spec/README.md) for the full v1.1 specification and
[../../../api-spec/examples/README.md](../../../api-spec/examples/README.md) for ready-to-use example lists.

## Provider Contract

A valid RimakiSB sound provider serves two JSON endpoints under a base URL `{base}`:

1. **Manifest** (first `200` wins):
   - `{base}/rimakisb/manifest.json`
   - `{base}/.well-known/rimakisb`
   - `{base}/rimakisb.json`
   Must return a JSON object with at least one marker:
   - `"rimakisb": true`, or `"provider": "rimakisb"`, or `"type": "rimakisb-sound-provider"`, or `"app": "rimakisb"`.
   Optional fields: `"name"` (<=48 chars), `"version"` (`"1.0"` or `"1.1"`), `"sounds"`, and `"auth"`.

2. **Catalog** (first `200` wins):
   - `{base}/rimakisb/sounds.json`
   - `{base}/rimakisb/catalog.json`
   - `{base}/rimakisb/sounds`
   Must return `{"sounds": [...]}` (or `{"results": [...]}` or a bare JSON array).
   Each sound object requires:
   - `"title"` (or `"name"`) — non-empty string
   - `"url"` (or `"direct"`, `"link"`, `"file"`, `"download"`) — `http`/`https` URL or relative path like `"/files/clip.mp3"`
   Optional entry fields: `"uploader"` (`"author"`, `"artist"`, `"channel"`), `"duration"` (seconds, numeric string, or `"m:ss"`), `"thumbnail"`.

## Authentication (v1.1)

For private/authenticated providers, add an `"auth"` object to the manifest:

```json
{
  "rimakisb": true,
  "provider": "rimakisb",
  "name": "Private Studio Sounds",
  "version": "1.1",
  "sounds": "/rimakisb/sounds.json",
  "auth": {
    "required": true,
    "type": "bearer",
    "header": "Authorization",
    "hint": "Paste your API token and click Add source."
  }
}
```

Supported `"type"` values:
- `"none"` — public static provider (v1 compatible)
- `"bearer"` — client sends `Authorization: Bearer <token>`
- `"api_key"` — client sends `X-API-Key: <token>` (or custom `"header"`)
- `"basic"` — client sends `Authorization: Basic <base64(user:pass)>`

Notes for server implementations:
- Serving `/rimakisb/manifest.json` publicly while protecting `/rimakisb/sounds.json` and `/files/*` lets RimakiSB discover `"auth"` metadata and show the `"hint"` in-game.
- Protecting the manifest endpoint itself is also supported: return HTTP `401`/`403` with `WWW-Authenticate` or JSON `{"error": "...", "auth": {...}}`.
- RimakiSB only attaches credentials to requests matching the provider's exact scheme, host, and port.

## Workflow

1. Scaffold a provider folder:
   ```bash
   python3 api-spec/tools/make_provider.py ./my-provider --name "My Sounds"
   # Or with auth metadata:
   python3 api-spec/tools/make_provider.py ./my-provider --name "My Private Sounds" --auth-type bearer
   ```
2. Populate sounds using `add_sound.py` or `sync_catalog.py`, or start from an example list in `api-spec/examples/lists/`.
3. Test locally (public or authenticated):
   ```bash
   python3 api-spec/examples/auth-server.py --auth bearer --token dev-secret-123 --catalog api-spec/examples/lists/memes-and-sfx.json
   ```
4. Verify in-game: **Settings → Library → Sources…** → enter URL (and optional Auth mode/token) → **Add source** → open **+ Add Sound** and select the provider.
