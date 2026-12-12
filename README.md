# RimakiSB

RimakiSB is a planned client-side Minecraft Java Edition Fabric mod for browsing,
organizing, adding, and playing custom sounds in-game. Its interface is intended
to feel like a compact media player, not an inventory screen.

> **Project status:** This repository currently contains a README and a source
> directory skeleton only. It is not yet a buildable or playable Minecraft mod;
> there is no implementation or build configuration.

## Planned experience

- Browse and search a library of sound cards with useful metadata.
- Add sounds from supported sources by searching or pasting a URL, with clear
  feedback when processing is unavailable.
- Configure a custom extractor in **Settings → Extractor** for unsupported
  sources. DRM-protected content is not bypassed.
- Keep playback controls accessible while browsing: play/pause, previous/next
  sound, rewind/forward, stop, repeat, and volume.
- Expose playback options such as speed, filters, and fade-out-on-stop in a
  compact popup. Keep sound-specific filters in the sound context menu; volume
  belongs in the player.
- Distinguish playing, paused, and idle states. Pausing preserves the current
  sound and position; idle does not show fabricated metadata.

## Project layout

The folders below reserve boundaries for the future implementation. They are
intentionally empty; playback, source processing, and UI behavior are not
implemented yet.

```text
src/
├── main/
│   ├── java/com/rimakisb/
│   │   ├── client/     # Minecraft client entrypoint, screens, and input
│   │   ├── audio/      # Playback control and playback state
│   │   ├── library/    # Sound metadata and library management
│   │   ├── source/     # Supported-source processing and extractor integration
│   │   └── config/     # User settings
│   └── resources/
│       └── assets/rimakisb/
│           ├── textures/ # UI artwork
│           └── lang/     # Translations
└── test/
    └── java/com/rimakisb/ # Tests for application logic
```

UI rendering and input should remain separate from playback and source-processing
logic where practical. The planned interface targets a compact, dark,
Minecraft-inspired canvas with readable pixel-inspired typography and restrained
decoration.

## Development

Build and run instructions will be added when the Fabric version, build
configuration, and initial implementation are established.
