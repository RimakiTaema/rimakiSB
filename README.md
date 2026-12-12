# RimakiSB

RimakiSB is a client-side Minecraft 26.2 Fabric soundboard. It runs on the client and has no required voice-chat or downloader mod dependencies.

## Requirements and build

- Minecraft 26.2, Java 25, Fabric Loader 0.19.5 or newer, and Fabric API 0.161.1+26.2 or newer for 26.2.
- Build with `./gradlew build`. The mod jar is written to `build/libs/`.
- The dev client used for this build was launched with Hotwire 0.9.7.5-beta on macOS (Apple Silicon).

## Use

- Press **B** (rebindable in Controls) to open the soundboard. Escape closes it; Ctrl+F focuses search.
- Place `.ogg` (Vorbis), `.wav`, or `.mp3` files in `.minecraft/rimakisb/sounds/`, then use **Reload**. The folder can be changed in Settings.
- Click a card to play it. Right-click for playback, hotkey, per-sound volume, filters, favorite, info, and delete actions. **Stop All** stops local playback.
- Search covers file names and available sidecar metadata. Favorites can be filtered. Sound files are decoded off the client thread; playback uses a separate 48 kHz mono PCM mixer so several clips can overlap.
- **Add Sound** supports browse/search through yt-dlp, URL detection, preview, trim, OGG Vorbis/WAV/MP3 output, normalization, and asynchronous progress/cancel. It requires `yt-dlp` and `ffmpeg` for conversion. Downloader binaries can be configured or installed into `.minecraft/rimakisb/bin/` from the first-run prompt/settings.
- Settings and source configuration are stored as JSON in `.minecraft/config/`.

## Executable discovery

RimakiSB first honors an existing configured path, then checks its local `rimakisb/bin` installation and executable search path. On macOS it also locates Homebrew at `/opt/homebrew/bin/brew` or `/usr/local/bin/brew`, runs `brew --prefix ffmpeg`, and uses that package's `bin/ffmpeg` when it is installed. If no binary is found, the UI can offer the local downloader installation. Processes are started with argument lists, never a shell.

## Voice chat

Simple Voice Chat and Plasmo Voice are optional. The build uses isolated runtime integration paths and selects an installed backend when available. Local playback works without either mod.

- **Simple Voice Chat:** the bridge uses the client sound merge event. The 26.2 dev client was tested without voice-chat mods; sound transmission to another player while the local player is not talking was not verified. Transmission may follow the voice mod's normal PTT/activation behavior.
- **Plasmo Voice:** the bridge injects into its client capture path. It was not verified with another player or on a 26.2 Plasmo Voice release. Its integration follows the voice activation/capture path; no independent transmit-while-muted behavior is claimed.
- Voice status explains when a backend is missing or unavailable. Remote audibility requires a compatible installed voice mod and was not verified in a two-client session.

## Compatibility and limitations

- The UI uses Minecraft's built-in font for native, crisp rendering. It has a responsive layout, but visual comparison was performed only on the current macOS dev-client window, not every GUI scale/window size listed in the design brief.
- Browse/search depends on the installed yt-dlp version and the selected extractor. Network retrieval, direct URL conversion, cancellation, and all source types were not end-to-end exercised in this pass.
- The tests cover audio filter behavior. Synthetic WAV, OGG Vorbis, and MP3 files were generated for the dev client and are not bundled with the mod.
- There was no two-client voice transmission test. Optional voice bridges therefore should be considered unverified for remote playback in this target environment.

## License

The mod is MIT licensed. Pixelify Sans is distributed under the SIL Open Font License; its license is included with the font resource.
