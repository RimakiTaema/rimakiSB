# RimakiSB Hosted Provider API — Specification v1.1

A **RimakiSB sound provider** is any HTTP(S) host that serves a small JSON
manifest plus a JSON sound catalog. Hosting a public provider needs nothing
more than static files; private/team providers can optionally require
**authentication** (Bearer token, API key header, or HTTP Basic auth) introduced
in **v1.1** (fully backwards-compatible with v1).

Once added, a provider appears in **Add Sound → Browse** as a selectable
platform. Picking it immediately lists **all** of the provider's sounds; the
user never has to type a query first.

## How it works

```
1. User adds the provider URL (and optional auth token/key) in-game
   Settings → Library → Sources… → paste URL → [Auth mode + Token] → Add source
2. Client verifies the provider (manifest check, §1, plus auth check if required, §3)
3. Provider confirmed → stored by the client in rimakisb_sources.json
4. In Add Sound → Browse, the provider shows in the platform dropdown
5. Selecting it fetches the catalog (§2) and lists every sound at once
6. Typing in the search box filters the loaded catalog locally
   (by title / uploader — no extra requests)
7. Each row's "Add" button downloads the sound file through the normal
   download dialog (including auth headers for same-origin audio URLs)
```

Conventions for all requests:

- Method `GET`, header `Accept: application/json`
- `User-Agent: RimakiSB/1.1 (provider check)` or `(provider catalog)`
- Redirects are followed
- Connect timeout 3s; manifest request timeout 4s; catalog request timeout 6s
- The base URL may include a sub-path (e.g. `https://example.com/sounds`) —
  every endpoint below is appended to that base path. Ports are allowed.
  Pasting a bare host (`example.com`) is treated as `https://example.com`.

---

## 1. Provider manifest (verification)

When the user clicks **Add source**, the client probes these paths **in order**
and stops at the first one that answers with a valid RimakiSB manifest:

| # | Path |
|---|------|
| 1 | `{base}/rimakisb/manifest.json` |
| 2 | `{base}/.well-known/rimakisb` |
| 3 | `{base}/rimakisb.json` |

A response counts as a RimakiSB manifest when **all** of these hold:

- HTTP status `200`
- Body parses as a JSON **object**
- At least one marker field is present:

| Field | Accepted value |
|-------|----------------|
| `rimakisb` | `true` (boolean) |
| `provider` | `"rimakisb"` |
| `type` | `"rimakisb-sound-provider"` |
| `app` | `"rimakisb"` |

Manifest fields:

| Field | Required | Description |
|-------|----------|-------------|
| marker (above) | **yes** (any one) | Identifies the host as a RimakiSB provider |
| `name` | no | Display name shown in-game. Truncated to 48 characters; if absent or blank, the host name is used instead |
| `version` | no | Informational only (e.g. `"1.0"` or `"1.1"`) |
| `sounds` | no | Informational catalog URL. The client probes the fixed catalog paths in §2 regardless |
| `auth` | no | Optional authentication descriptor object (see §3) |

Minimal public manifest:

```json
{
  "rimakisb": true,
  "name": "My Sounds",
  "version": "1.0"
}
```

See [`examples/manifest.json`](examples/manifest.json),
[`examples/auth-manifest.json`](examples/auth-manifest.json), and
[`examples/api-key-manifest.json`](examples/api-key-manifest.json).

---

## 2. Sound catalog

When the user selects the provider in Browse, the client fetches the catalog
from the first of these paths that answers `200` with a parseable catalog:

| # | Path |
|---|------|
| 1 | `{base}/rimakisb/sounds.json` |
| 2 | `{base}/rimakisb/catalog.json` |
| 3 | `{base}/rimakisb/sounds` |

Response shape — a JSON object with a `sounds` array (`results` is also
accepted, as is a bare top-level array):

```json
{
  "sounds": [
    {
      "title": "Rainy Window Lofi",
      "uploader": "My Sounds",
      "duration": 187,
      "url": "/files/rainy-window.mp3"
    }
  ]
}
```

Entry fields:

| Field | Required | Description |
|-------|----------|-------------|
| `title` (alias `name`) | **yes** | Sound title. Entries with a blank title are skipped |
| `url` (aliases `direct`, `link`, `file`, `download`) | **yes** | Direct link to the audio file. `http`/`https` only; relative URLs are resolved against the provider base URL. Entries with a missing/invalid URL are skipped |
| `uploader` (aliases `author`, `artist`, `channel`) | no | Shown under the title. Defaults to the provider name |
| `duration` | no | Length as a number of seconds (`187`), a numeric string (`"187"`), or `"m:ss"` / `"h:mm:ss"` (`"3:07"`). Defaults to `0` |
| `thumbnail` (aliases `thumb`, `image`) | no | Optional artwork URL |

Notes:

- The **whole catalog is listed immediately** on selection — there is no
  pagination or search endpoint in v1/v1.1.
- The catalog is cached by the client for the session; local filtering while
  typing reuses it (no network requests).

See [`examples/sounds.json`](examples/sounds.json) and the categorized example
catalogs under [`examples/lists/`](examples/lists/).

---

## 3. Authentication (v1.1)

Public providers need no `auth` block. Private or rate-limited providers can
require credentials on manifest, catalog, and/or audio file requests.

### Manifest `auth` object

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
    "hint": "Paste your studio API token and click Add source."
  }
}
```

| Field | Type | Description |
|-------|------|-------------|
| `required` | boolean | When `true`, the client requires a token/key and validates catalog access before adding the provider |
| `type` | string | `"none"`, `"bearer"`, `"api_key"` (aliases `"header"`, `"x-api-key"`), or `"basic"` |
| `header` | string | Optional custom HTTP header name. Defaults to `Authorization` for `bearer`/`basic`, and `X-API-Key` for `api_key` |
| `hint` | string | Optional short message shown in-game when authentication is requested |

### Supported auth schemes

| `type` | Default Header | Sent Header Value |
|--------|----------------|-------------------|
| `bearer` | `Authorization` | `Bearer <token>` (or raw value if it already starts with `Bearer `) |
| `api_key` | `X-API-Key` | `<token>` |
| `basic` | `Authorization` | `Basic <base64(user:pass)>` (automatically Base64-encoded if `user:pass` contains `:`) |

### `401` / `403` challenges

- A provider may serve `/rimakisb/manifest.json` publicly (recommended so the
  client discovers `auth.type`, `auth.header`, and `auth.hint`), and require auth
  on `/rimakisb/sounds.json` and `/files/*`.
- If the manifest endpoint itself returns `401` or `403`, the client inspects
  `WWW-Authenticate` and optional JSON `{"error": "...", "auth": {...}}`,
  auto-selects the discovered auth mode in **Settings → Sources**, and prompts
  the user to enter their token/key.

### Credential scoping & security

- Credentials are **only** sent to URLs whose **scheme, host, and port** match
  the registered provider's `providerUrl` (including manifest checks, catalog
  fetches, audio previews, and downloads). Off-origin URLs never receive the
  provider's credentials.
- Tokens are stored in `.minecraft/config/rimakisb_sources.json` and are never
  written to log output.

---

## 4. Audio files

- `url` should point straight at a downloadable audio file
  (`.mp3`, `.ogg`, `.wav`, `.flac`, `.m4a`, `.aac`, …) over HTTP(S).
- **CORS is not required** — the client is a desktop app, not a browser.
- Any static host works for public providers (GitHub Pages, Netlify, a plain
  `python3 -m http.server`, …); authenticated providers can use any reverse
  proxy (Nginx, Caddy, Cloudflare Workers) or [`examples/auth-server.py`](examples/auth-server.py).

---

## 5. API Example Lists

Ready-to-use manifests, example catalogs, and a runnable test server live in
[`examples/`](examples/):

| File | Purpose |
|------|---------|
| [`examples/README.md`](examples/README.md) | Index and instructions for testing all examples |
| [`examples/manifest.json`](examples/manifest.json) | Public v1 provider manifest |
| [`examples/auth-manifest.json`](examples/auth-manifest.json) | Bearer-authenticated v1.1 manifest |
| [`examples/api-key-manifest.json`](examples/api-key-manifest.json) | `X-API-Key` authenticated v1.1 manifest |
| [`examples/sounds.json`](examples/sounds.json) | Basic v1 example catalog |
| [`examples/lists/memes-and-sfx.json`](examples/lists/memes-and-sfx.json) | Short SFX and meme clips example list |
| [`examples/lists/ambient-and-music.json`](examples/lists/ambient-and-music.json) | Longer music and ambient soundscapes list |
| [`examples/lists/stream-alerts.json`](examples/lists/stream-alerts.json) | Alert cues and stingers list |
| [`examples/lists/authenticated-private.json`](examples/lists/authenticated-private.json) | Private/team authenticated catalog example |
| [`examples/auth-server.py`](examples/auth-server.py) | Zero-dependency Python 3 test provider with Bearer/API-Key/Basic auth |

---

## 6. AI Agent Skills

Machine-readable `SKILL.md` guides for AI coding agents (Codex, Antigravity,
OpenCode, Claude Code) live in [`skills/`](skills/) (and are mirrored in
`.agents/skills/` for automatic repository discovery):

| Skill | Purpose |
|-------|---------|
| [`skills/rimakisb-provider/SKILL.md`](skills/rimakisb-provider/SKILL.md) | Build, authenticate, serve, and validate a RimakiSB sound provider |
| [`skills/rimakisb-catalog-automation/SKILL.md`](skills/rimakisb-catalog-automation/SKILL.md) | Automate sound folder watching, duration probing, and catalog syncing |

---

## 7. Client behaviour summary

| Behaviour | Detail |
|-----------|--------|
| Add provider | Settings → Library → Sources… → paste URL (plus optional Auth mode & token) → **Add source** |
| Identity | Stored in `rimakisb_sources.json`; links pasted from that host are recognised as that source in Add Sound |
| Display name | Manifest `name`, else the host |
| Browse dropdown | Lists YouTube / SoundCloud (if enabled) plus every enabled hosted provider by name |
| On select | Catalog (§2) loads immediately, no query needed; empty catalog shows "No sounds yet" |
| Search box | Filters the cached catalog locally by title/uploader |
| Enable/disable/remove | Managed in the same Sources screen; built-in sources keep their toggles there too |

## 8. Troubleshooting

| In-game message | Meaning |
|-----------------|---------|
| "Enter a valid provider URL…" | Empty or malformed URL |
| "That provider is already added…" | Same host/base already registered (enter a token to update auth) |
| "Authentication required — enter token/API key…" | Provider manifest or server requires auth (`401`/`403` or `auth.required: true`) |
| "Authentication failed (401/403)…" | Token/API key was rejected by the provider |
| "Couldn't reach that host…" | DNS/connect failure or timeout on every probe |
| "Not a RimakiSB sound provider…" | Host reachable, but no manifest marker served at any §1 path |
| "Couldn't load sounds from \<provider\>." | Verified provider, but no catalog answered at any §2 path |

## 9. Automating sound adding

Drop-in Python tools in [`tools/`](tools/) manage the catalog for you:
`make_provider.py` scaffolds a provider (including optional `--auth-type`),
`add_sound.py` adds one sound, and `sync_catalog.py --watch` automatically
adds/removes sounds as files come and go (with optional `--deploy-cmd`
publishing). See [AUTOMATED-SOUND-ADDING.md](AUTOMATED-SOUND-ADDING.md).

## 10. Versioning

This is **API v1.1**. Unknown/extra fields are ignored by clients, so providers
can add fields freely. All v1 manifests and catalogs remain 100% valid in v1.1.
