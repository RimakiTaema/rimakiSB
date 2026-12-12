# RimakiSB Hosted Provider API — Specification v1

A **RimakiSB sound provider** is any HTTP(S) host that serves a small JSON
manifest plus a JSON sound catalog. Hosting a provider needs nothing more than
static files — no account, no authentication, no server-side code (v1).

Once added, a provider appears in Add Sound → Browse as a selectable platform.
Picking it immediately lists **all** of the provider's sounds; the user never
has to type a query first.

## How it works

```
1. User adds the provider URL in-game
   Settings → Library → Sources… → paste URL → Add source
2. Client verifies the provider (manifest check, §1)
3. Provider confirmed → stored by the client, keyed by host
4. In Add Sound → Browse, the provider shows in the platform dropdown
5. Selecting it fetches the catalog (§2) and lists every sound at once
6. Typing in the search box filters the loaded catalog locally
   (by title / uploader — no extra requests)
7. Each row's "Add" button downloads the sound file through the normal
   download dialog
```

Conventions for all requests:

- Method `GET`, header `Accept: application/json`
- `User-Agent: RimakiSB/1.0 (provider check)` or `(provider catalog)`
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
| `version` | no | Informational only (e.g. `"1.0"`) |
| `sounds` | no | Informational catalog URL. The client probes the fixed catalog paths in §2 regardless |

If no endpoint returns a marker, the source is **rejected** with
"Not a RimakiSB sound provider — no RimakiSB manifest found at that URL."
Unreachable hosts, invalid URLs, and already-added providers are likewise
rejected before anything is stored.

Minimal manifest:

```json
{
  "rimakisb": true,
  "name": "My Sounds",
  "version": "1.0"
}
```

See [`examples/manifest.json`](examples/manifest.json).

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
  pagination or search endpoint in v1.
- The catalog is cached by the client for the session; local filtering while
  typing reuses it (no network requests).

See [`examples/sounds.json`](examples/sounds.json).

---

## 3. Audio files

- `url` should point straight at a downloadable audio file
  (`.mp3`, `.ogg`, `.wav`, …) over HTTP(S).
- v1 has **no authentication**: the client sends no credentials, cookies or
  extra headers when downloading.
- **CORS is not required** — the client is a desktop app, not a browser.
- Any static host works (GitHub Pages, Netlify, a plain `python3 -m http.server`,
  …).

---

## 4. Complete example (static hosting)

Folder layout on the provider host:

```
your-site/
├── rimakisb/
│   ├── manifest.json     ← §1
│   └── sounds.json       ← §2
└── files/
    ├── rainy-window.mp3
    ├── sunny-drive.mp3
    └── night-mall.ogg
```

Ready-made samples are in [`examples/`](examples/). With those files served,
adding `https://your-site/` in Settings → Sources… verifies instantly, and
the three example sounds appear in Browse as soon as the provider is picked.

---

## 5. Client behaviour summary

| Behaviour | Detail |
|-----------|--------|
| Add provider | Settings → Library → Sources… → paste URL → **Add source**. Verification (§1) runs with a "Checking provider…" progress bar; Esc cancels |
| Identity | Stored by host (`rimakisb_sources.json`); duplicate hosts/bases are rejected. Links pasted from that host are recognised as that source in Add Sound |
| Display name | Manifest `name`, else the host |
| Browse dropdown | Lists YouTube / SoundCloud (if enabled) plus every enabled hosted provider by name |
| On select | Catalog (§2) loads immediately, no query needed; empty catalog shows "No sounds yet" |
| Search box | Filters the cached catalog locally by title/uploader |
| Enable/disable/remove | Managed in the same Sources screen; built-in sources keep their toggles there too |

## 6. Troubleshooting

| In-game message | Meaning |
|-----------------|---------|
| "Enter a valid provider URL…" | Empty or malformed URL |
| "That provider is already added." | Same host/base already registered |
| "Couldn't reach that host…" | DNS/connect failure or timeout on every probe |
| "Not a RimakiSB sound provider…" | Host reachable, but no manifest marker served at any §1 path |
| "Couldn't load sounds from \<provider\>." | Verified provider, but no catalog answered at any §2 path |

## 7. Automating sound adding

Drop-in Python tools in [`tools/`](tools/) manage the catalog for you:
`make_provider.py` scaffolds a provider, `add_sound.py` adds one sound, and
`sync_catalog.py --watch` automatically adds/removes sounds as files come
and go (with optional `--deploy-cmd` publishing). See
[AUTOMATED-SOUND-ADDING.md](AUTOMATED-SOUND-ADDING.md) for how to create and
run the automated system.

## 8. Versioning

This is **API v1**. Unknown/extra fields are ignored by clients, so providers
can add fields freely. Breaking changes would bump the spec version; clients
keep accepting the v1 endpoints above.
