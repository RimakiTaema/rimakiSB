# RimakiSB (rimakisb) — Implementation Plan (Revised)

## Minecraft 26.2 Fabric Toolchain (Verified)
| Component | Version | Source |
|-----------|---------|--------|
| Java | 25 | Linen template, Fabric 26.2 announcement |
| Gradle | 9.7.1 | Loom 1.18.2 requirement |
| Fabric Loader | 0.19.5 | Linen pinned versions for 26.2 |
| Fabric API | 0.161.0+26.2 | Modrinth / Linen template |
| Loom | 1.18.2 (`net.fabricmc.fabric-loom`) | Linen template |
| Mappings | **None** — official unobfuscated names built into the game | Fabric 26.2 announcement |
| Dependency config | `implementation` (not `modImplementation`) | Loom 1.17+ migration guide |

---

## Project Structure
```
src/main/java/net/rimaki/rimakisb/
├── RimakiSB.java                    # ClientModInitializer entry point
├── config/
│   ├── ConfigScreen.java            # Vanilla widget config screen + Mod Menu hook
│   ├── ConfigManager.java           # JSON load/save/validation (Gson)
│   ├── RimakiConfig.java            # Config data class (master vol, local vol, voice vol, backend, folder, columns, toggles)
│   └── SoundSettings.java           # Per-sound overrides (Map<String, SoundConfig>)
├── sound/
│   ├── SoundRegistry.java           # Scans folder, caches metadata, reload button
│   ├── SoundEntry.java              # Data: id, file, name, duration, sourceMeta (optional)
│   ├── SourceMetadata.java          # Sidecar JSON: title, url, platform, duration, downloadDate
│   ├── AudioDecoder.java            # Decode ogg/wav/mp3 → PCM frames (any rate/channels)
│   ├── AudioResampler.java          # Resample to 48kHz mono 16-bit PCM (960 samples/frame)
│   ├── SoundPlayer.java             # Local playback mixer (OpenAL SourceDataLine pool)
│   └── RingBuffer.java              # Lock-free SPSC ring buffer per sound
├── voice/
│   ├── VoiceBridge.java             # Interface: isAvailable(), isConnected(), isMuted(), submitPcm(short[]), stop()
│   ├── SimpleVoiceChatBridge.java   # SVC implementation (voicechat entrypoint class)
│   ├── PlasmoVoiceBridge.java       # PV implementation (addon + client source line)
│   ├── PlasmoVoiceAddon.java        # @Addon class, loaded conditionally
│   └── VoiceManager.java            # Detects mods via FabricLoader, manages active bridge
├── downloader/
│   ├── DownloaderManager.java       # Async orchestration, progress callbacks
│   ├── YtDlpResolver.java           # Auto-detect/download yt-dlp + ffmpeg (OS/arch, SHA256)
│   ├── DownloadTask.java            # Single download: progress, cancel, errors, security
│   ├── SourceRegistry.java          # Built-in sources + custom yt-dlp args
│   └── MetadataWriter.java          # Sidecar JSON
├── gui/
│   ├── SoundboardScreen.java        # Main GUI: grid, search, favorites, voice status
│   ├── AddSoundScreen.java          # URL input, trim, source selector, progress
│   ├── components/
│   │   ├── SoundButton.java         # Animated button, right-click context menu
│   │   ├── SearchBar.java
│   │   ├── VoiceStatusIndicator.java # Colored squares, no emoji
│   │   └── ProgressOverlay.java
│   ├── ToastManager.java            # Error/success toasts (vanilla style)
│   └── ContextMenu.java             # Right-click menu for sound buttons
├── keybind/
│   ├── KeybindManager.java          # Main keybind (B) + per-sound hotkeys
│   └── HotkeyRegistry.java          # Persists per-sound key assignments in config
├── util/
│   ├── FileUtil.java                # Sanitize filenames (Unicode, traversal, reserved names)
│   ├── AudioUtil.java               # PCM mixing, volume scaling, normalization (EBU R128)
│   └── ThreadUtil.java              # Executors, game-thread safety
└── mixin/                           # (empty unless needed)
```

---

## Build & Dependencies (Gradle Kotlin DSL — `build.gradle.kts`)

```kotlin
plugins {
    id("fabric-loom") version "1.18.2"
    id("java")
    // No mappings plugin — 26.2 uses built-in names
}

group = "net.rimaki.rimakisb"
version = "1.0.0"
java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

repositories {
    mavenCentral()
    maven { url = uri("https://maven.maxhenkel.de/repository/public") } // SVC API
    maven { url = uri("https://repo.plasmoverse.com/releases") }       // PV API
    maven { url = uri("https://api.modrinth.com/maven") }              // Modrinth deps
    maven { url = uri("https://jitpack.io") }                          // Some audio libs
}

dependencies {
    // Minecraft + Fabric (no mappings line)
    minecraft("com.mojang:minecraft:26.2")
    modImplementation("net.fabricmc:fabric-loader:0.19.5")
    implementation("net.fabricmc.fabric-api:fabric-api:0.161.0+26.2")

    // Audio decoding — bundled at runtime via `include`
    // OGG: Minecraft's STB Vorbis (net.minecraft.client.sound.OggAudioStream) — already on classpath
    // WAV: javax.sound.sampled (JDK) — works out of the box
    // MP3: Minimal decoder bundled — use "com.github.hiennguyen2001:mp3spi:1.9.6" or similar small jar
    implementation("com.googlecode.soundlibs:mp3spi:1.9.6") // MP3 SPI provider
    // No Tritonus/VorbisSPI/JLayer — unmaintained, SPI fragile under Fabric classloader

    // Voice chat APIs (compileOnly — soft deps)
    compileOnly("de.maxhenkel.voicechat:voicechat-api:2.6.25") // SVC API — **UNVERIFIED for 26.2**
    compileOnly("su.plo.voice.api:client:2.1.11")              // PV client API — **UNVERIFIED for 26.2**

    // Mod Menu (optional)
    modCompileOnly("me.shedaniel:modmenu:20.0.1+26.2")

    // JSON config
    implementation("com.google.code.gson:gson:2.11.0")

    // Testing
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
}

// Bundle runtime deps into the mod jar
tasks.withType<Jar> {
    from(configurations.runtimeClasspath.filter { it.name.startsWith("mp3spi") || it.name.startsWith("tritonus") })
    manifest {
        attributes["Main-Class"] = "net.rimaki.rimakisb.RimakiSB"
    }
}

tasks.named<JavaCompile>("compileJava") {
    options.encoding = "UTF-8"
    options.release = 25
}
```

**Notes:**
- No `mappings` block — 26.2 uses Mojang's official names directly.
- `modImplementation` only for Fabric Loader/API; everything else `implementation` or `compileOnly`.
- MP3 decoder bundled via `include` (from `configurations.runtimeClasspath` filter). OGG uses Minecraft's internal STB Vorbis (`OggAudioStream` / `net.minecraft.util.SoundUtil`). WAV uses `javax.sound.sampled.AudioSystem`.
- SVC API 2.6.25 and PV API 2.1.11 are latest known versions; **no 26.2-specific builds confirmed**. Compile against these, mark bridges as untested until verified in-game.

---

## fabric.mod.json

```json
{
  "schemaVersion": 1,
  "id": "rimakisb",
  "version": "1.0.0",
  "name": "RimakiSB",
  "description": "A polished soundboard mod with voice chat integration and YouTube downloader.",
  "authors": ["Rimaki"],
  "contact": {},
  "license": "MIT",
  "icon": "assets/rimakisb/icon.png",
  "environment": "client",
  "entrypoints": {
    "client": ["net.rimaki.rimakisb.RimakiSB"],
    "voicechat": ["net.rimaki.rimakisb.voice.SimpleVoiceChatBridge"]
  },
  "depends": {
    "fabricloader": ">=0.19.5",
    "fabric-api": ">=0.161.0+26.2",
    "minecraft": ">=26.2"
  },
  "suggests": {
    "voicechat": "*",
    "plasmovoice": "*",
    "modmenu": "*"
  },
  "custom": {
    "modmenu": {
      "links": {
        "source": "https://github.com/rimaki/RimakiSB",
        "issues": "https://github.com/rimaki/RimakiSB/issues"
      },
      "config": {
        "type": "yacl", // placeholder; actual integration is manual via ModMenuApi
        "class": "net.rimaki.rimakisb.config.ConfigScreen"
      }
    }
  }
}
```

- **No `client` entrypoint for PlasmoVoice addon** — loaded conditionally from `VoiceManager` after `FabricLoader.isModLoaded("plasmovoice")`.
- `minecraft`: `">=26.2"` (allows future 26.x).

---

## Audio Decoding & Local Playback (Design Decisions)

### Decoding
| Format | Method | Rationale |
|--------|--------|-----------|
| **OGG (Vorbis)** | `net.minecraft.client.sound.OggAudioStream` / internal STB Vorbis via reflection or `SoundUtil` | Ships with Minecraft, no extra dep, proven in-game |
| **WAV** | `javax.sound.sampled.AudioSystem.getAudioInputStream` | JDK built-in, reliable |
| **MP3** | Bundled `mp3spi` (SPI provider) → `AudioSystem` | Small (~200KB), works via standard SPI, included in jar |

**No Tritonus/VorbisSPI/JLayer** — unmaintained, SPI lookup breaks under Fabric's isolated classloaders.

### Resampling
- All decoded PCM → `AudioResampler` → **48kHz mono 16-bit PCM**, 960 samples/frame (20ms).
- Use linear interpolation or `javax.sound.sampled.AudioFormatConversionProvider` (JDK) for simplicity; quality is sufficient for voice chat.

### Local Playback Mixer
**Vanilla `SoundEngine` cannot play arbitrary PCM** — it only triggers registered `SoundEvent`s.  
**Solution**: Custom OpenAL mixer using LWJGL's `AL10`/`ALC10` (already on classpath via Minecraft).

- **`SoundPlayer`** manages a pool of `SourceDataLine` / OpenAL sources.
- Each playing sound gets a source; feeder thread pulls from its `RingBuffer`, mixes with master/local volume, writes to OpenAL.
- **Clipping protection**: Soft limiter (tanh) or hard clamp at ±32767 after mixing.
- **Concurrency**: Up to 32 simultaneous sources (configurable). Oldest stopped when pool exhausted.
- **Cleanup**: Sources returned to pool on sound end.

---

## Voice Chat Integration

### Simple Voice Chat (SVC) — **UNVERIFIED for 26.2**
- **Entrypoint**: `voicechat` in `fabric.mod.json` → `SimpleVoiceChatBridge implements VoicechatPlugin`
- **Hook**: Register listener for `MergeClientSoundEvent` (client-side).
- **Critical unverified question**: Does `MergeClientSoundEvent` fire **every 20ms regardless of mic state** (muted, PTT not held, voice activation below threshold)?
  - If **yes**: Soundboard audio mixes into mic stream always → works.
  - If **no** (only fires when mic is "active"): Soundboard won't transmit without PTT/voice activation. **Limitation documented.**
- **Mechanism**: In `mergeAudio(short[] buffer)`, mix our pre-resampled frames (apply voice chat volume).
- **Mute/Deafen**: Event still fires per docs, but SVC may zero the buffer before sending. Respect `isMuted()`.
- **Audio format**: 48kHz mono 16-bit PCM, 960 samples (matches SVC expectation).

### Plasmo Voice (PV) — **UNVERIFIED for 26.2**
- **Addon**: `@Addon(id="pv-addon-rimakisb", ...)` class `PlasmoVoiceAddon implements AddonInitializer`
- **Load**: `VoiceManager` calls `PlasmoVoiceClient.getAddonsLoader().load(addon)` **only if** `FabricLoader.isModLoaded("plasmovoice")`.
- **Hook**: Register a `ClientSourceLine` ("soundboard") via `ClientSourceLineManager.register()`.
- **Source**: Create `ClientDirectSource` on that line (heard by local player + transmitted to proximity/group).
- **Audio feeding**: Implement `AudioFrameProvider` → `provide20ms()` pulls from our ring buffer.
- **PTT/Voice Activation**: 
  - PV's `ActivationManager` controls when microphone captures.
  - **Approach**: Register a custom `ClientActivation` ("soundboard") that user can bind to PTT or set to voice activation. When sound plays, programmatically activate it via `ActivationManager.activate("soundboard")` **if API exists**.
  - **Fallback**: If no programmatic activation, user must hold PTT while sound plays (documented limitation).
- **Class/method names unverified**: `ClientActivationManager`, `activate()`, `ClientDirectSource.createAudioSender()` — need to confirm against PV 2.1.11 javadoc.

### Auto Backend Selection
- Config: `voiceBackend = AUTO | SIMPLE_VOICE_CHAT | PLASMO_VOICE`
- `AUTO`: At startup + on connection change, `VoiceManager.detectAvailable()` → prefer connected backend. If both, prefer SVC (wider adoption). Re-evaluate on `VoicechatConnectionEvent` / PV connection events.

---

## Downloader Architecture (Hardened)

### yt-dlp / ffmpeg Resolution (`YtDlpResolver`)
- **Auto-detect**: Check `PATH` for `yt-dlp` and `ffmpeg`.
- **Fallback download**: 
  - Fetch latest release assets from `https://github.com/yt-dlp/yt-dlp/releases` and `https://github.com/BtbN/FFmpeg-Builds/releases`.
  - Pick asset by `System.getProperty("os.name")` + `os.arch` (Windows x64, macOS arm64/x64, Linux x64/arm64).
  - **Verify SHA2-256** against `SHA2-256SUMS` / `.sha256` file from same release.
  - Save to `.minecraft/rimakisb/bin/`.
  - Prompt user with confirmation dialog before download.
- **Timeouts**: 30s connect, 5min read per binary.

### DownloadTask (Security & Correctness)
```java
// yt-dlp args (no shell, argument array)
List<String> args = new ArrayList<>();
args.add(ytDlpPath);
args.add("--newline");
args.add("--progress-template"); args.add("download:%(progress._percent_str)s");
args.add("--no-playlist");
args.add("-f"); args.add("bestaudio");
args.add("--extract-audio");
args.add("--audio-format"); args.add("vorbis");      // NOT "ogg" — vorbis codec in ogg container
args.add("--audio-quality"); args.add("5");          // ~128kbps Vorbis
args.add("-o"); args.add(tempOutputPath + ".%(ext)s");
args.add("--");                                      // End of options
args.add(sanitizedUrl);                              // Only http/https, reject leading "-"
```
- **Trim**: If start/end set, pipe to ffmpeg:
  ```bash
  ffmpeg -y -ss <start> -to <end> -i input.ogg -c:a libvorbis -q:a 5 output.ogg
  ```
  (Uses `libvorbis`, not `libopus` — Vorbis decoder can't read Opus.)
- **Normalize (optional)**: `ffmpeg -af "loudnorm=I=-16:TP=-1.5:LRA=11"` (EBU R128).
- **Progress**: Parse `--newline` output lines matching `download:XX%`.
- **Cancel**: `process.destroyForcibly()` → delete temp files.
- **Errors**: Match stderr for "geoblock", "private", "404", "network", "ffmpeg not found" → localized toast.

### Filename Sanitization (`FileUtil.sanitizeFileName`)
- Allow Unicode letters: `\\p{L}\\p{N}._- ` (letters, numbers, dot, underscore, hyphen, space).
- Replace other chars with `_`.
- Trim to 200 chars.
- **Block path traversal**: Reject `..`, `:`, `/`, `\\`, null bytes.
- **Block Windows reserved names**: `CON`, `PRN`, `AUX`, `NUL`, `COM1-9`, `LPT1-9` (case-insensitive, with/without extension).
- **Unique**: Append `_1`, `_2` if collision.

### Sources System
- Built-in: YouTube, SoundCloud, Bandcamp, Vimeo, direct HTTP(S) (all via yt-dlp).
- Config: Enable/disable per source, custom yt-dlp args per source.
- No platform-specific code — yt-dlp handles extraction.

---

## Config (Vanilla Widgets + Mod Menu)

### `ConfigManager` (Gson-based JSON)
- File: `.minecraft/config/rimakisb.json`
- Schema: `RimakiConfig` (masterVol, localVol, voiceVol, voiceBackend, soundFolder, guiColumns, playLocally, pushToVoiceChat, perSoundSettings Map).
- Validation on load: clamp volumes 0.0–2.0, columns 1–10, folder create if missing.
- Save on change + periodic (5s debounce).

### `ConfigScreen` (Vanilla)
- Extends `Screen`, uses `GridWidget`, `SliderWidget`, `CyclingButtonWidget`, `TextFieldWidget`, `ButtonWidget`.
- Categories: General, Voice Chat, Downloader, Hotkeys.
- **Mod Menu integration**: Implement `ModMenuApi` entrypoint (fabric.mod.json `custom.modmenu.config.class`) returning `Screen` factory. Mod Menu 20+ supports this.

---

## GUI/UX (Vanilla Widgets, Dark Theme)

- **Theme**: Background `0xFF1E1E1E`, Panel `0xFF252525`, Accent `0xFF4A9EFF`, Text `0xFFE0E0E0`.
- **Animations**: Button hover `scale 1.02`, press `scale 0.98`, alpha fade 150ms (handled in `SoundButton.render` with `Util.getMeasuringTimeMs()`).
- **Grid**: `GridLayout` with configurable columns, smooth scroll via `ScrollableWidget`.
- **Search**: Debounced 150ms, filters `SoundEntry.name` + `SourceMetadata.title/platform`.
- **Right-click context menu**: `ContextMenu` (custom, not vanilla right-click — Minecraft doesn't support it natively on buttons). Options: Assign Hotkey, Set Volumes, Toggle Favorite, Delete, Open Folder, Show Metadata.
- **Voice Status Indicator**: Top-right colored squares:
  - Backend: SVC=blue, PV=green, None=gray
  - State: Connected=bright, Connecting=yellow pulse, Disconnected=dim, Muted=red overlay
  - Rendered as `fill(Rect)` + `drawString` for label.
- **No emoji** — vanilla font can't render them.
- **Empty state**: Centered "No sounds yet" + `ButtonWidget("Open Folder")` + `ButtonWidget("Add Sound")`.
- **Tooltips**: `renderTooltip` — name, duration (mm:ss), source (on hover), hotkey hint.
- **Lang file**: `assets/rimakisb/lang/en_us.json` — all strings.

---

## Keybinds

- **Main**: `KeyBinding("rimakisb.key.open", GLFW_KEY_B, "rimakisb.category")` → opens `SoundboardScreen`.
- **Per-sound**: Stored in `HotkeyRegistry` (Map<String, Integer keyCode>). Right-click → "Assign Hotkey" → waits for next key press (captured in `SoundboardScreen.keyPressed`).
- **Conflict handling**: If key already bound to another sound, ask to reassign or override.

---

## Unverified / Risk Items (Must Test In-Game)

| Item | Status | Mitigation |
|------|--------|------------|
| SVC `MergeClientSoundEvent` fires when mic inactive | **UNVERIFIED** | Test on 26.2; if not, document PTT requirement |
| SVC API 2.6.25 compatibility with 26.2 | **UNVERIFIED** | Compile against it; runtime test |
| PV API 2.1.11 client addon on 26.2 | **UNVERIFIED** | Compile against it; runtime test |
| PV `ClientActivationManager.activate()` exists | **UNVERIFIED** | Check javadoc; fallback to manual PTT |
| Minecraft's STB Vorbis accessible via `OggAudioStream` | **LIKELY** | Used by other mods; test reflection access |
| OpenAL mixer works alongside Minecraft's audio | **LIKELY** | LWJGL OpenAL context shared; test |
| Mod Menu config integration API | **PARTIAL** | Mod Menu 20+ has `ModMenuApi`; verify |
| yt-dlp/ffmpeg binary download + SHA256 on all OS | **UNTESTED** | Implement, test on CI or manual |

---

## Build & Test Checklist
- [ ] `./gradlew build` passes (jar in `build/libs/rimakisb-1.0.0.jar`)
- [ ] Mod loads on client **without** voice chat mods (no ClassNotFound)
- [ ] Mod loads with **SVC only** → voice chat transmits (or documented limitation)
- [ ] Mod loads with **PV only** → voice chat transmits (or documented limitation)
- [ ] Mod loads with **both** → auto-select works, manual override works
- [ ] Sounds play locally (multiple simultaneous, volume, clipping)
- [ ] Downloader works (YouTube, direct URL, trim, normalize, cancel, errors)
- [ ] Config persists, Mod Menu "Config" button opens screen
- [ ] Per-sound hotkeys work, persist
- [ ] No crashes on bad files, missing binaries, network errors, Unicode filenames
- [ ] README written with build steps, usage, voice chat setup, downloader setup

---

## README Outline
1. **Requirements**: Java 25, Fabric Loader 0.19.5, Fabric API 0.161.0+26.2
2. **Installation**: Drop jar in `mods/`
3. **Usage**: Press `B` → GUI → click sounds. Right-click for hotkeys/volumes.
4. **Voice Chat**: Auto-detects SVC/PV. Configure in gear menu. **Limitations**: SVC may require PTT; PV may require manual activation.
5. **Downloader**: "Add Sound" tab → paste URL → name → optional trim → Download. yt-dlp/ffmpeg auto-downloaded on first use.
6. **Sounds Folder**: `.minecraft/rimakisb/sounds/` — drop ogg/wav/mp3 manually.
7. **Building**: `./gradlew build` (needs JDK 25)
8. **License**: MIT