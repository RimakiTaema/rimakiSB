# RimakiSB AI Agent Skills

Machine-readable `SKILL.md` files for AI agents (Codex, Antigravity, OpenCode,
Claude Code) working with the RimakiSB Hosted Provider API.

## Available Skills

- [`rimakisb-provider/SKILL.md`](rimakisb-provider/SKILL.md) — Create, configure authentication (`none` / `bearer` / `api_key` / `basic`), serve, and validate a RimakiSB sound provider.
- [`rimakisb-catalog-automation/SKILL.md`](rimakisb-catalog-automation/SKILL.md) — Automate sound ingestion, duration probing, and catalog syncing with `api-spec/tools/`.

These same skills are also registered at `.agents/skills/` at the repository root
so compatible AI agents discover them automatically.
