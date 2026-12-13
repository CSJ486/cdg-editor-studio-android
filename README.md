# CD+G Editor Studio

An offline Android karaoke and CD Graphics (`.cdg`) authoring studio built with Kotlin, Jetpack Compose, and Material 3. Create, edit, sync, inspect, and export classic 300×216 16-color CD+G karaoke tracks directly on your device.

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![UI](https://img.shields.io/badge/Material%203-Adaptive%20UI-00B4D8)

---

## Features

### Live CD+G Monitor & Transport
- **Pixel-Accurate 300×216 Renderer**: Nearest-neighbor CD+G subcode decoder (`50×18` tiles, 16-color 12-bit RGB444 palette) with optional tile-grid and `288×192` TV safe-area overlays.
- **Smooth Playback & Variable Scan Speed**: Powered by AndroidX Media3 ExoPlayer with instant non-blocking preview scrubbing, single-packet stepping, and custom visual scan speeds from `0.25x` up to `20x`.
- **Undo / Redo & Crash Recovery**: Full project history stack with automatic session autosave.

### Multi-Track Timeline
- **Synchronized Tracks**: Time ruler, audio waveform with beat onset markers, lyrics, graphic layers, palette fades/cycles, timed screen clears, and a real-time packet density heat map (300 packets/sec CD+G bandwidth budget).
- **Auto-Following White Playhead Line**: Smoothly tracks playback across all tracks and automatically scrolls the timeline viewport to keep the playhead in view.
- **Direct Manipulation & Fine-Tune Sync**: Drag lyric, graphic, palette, and clear blocks left or right to adjust sync timestamps, drag the right handle to trim duration, or use the selected lyric fine-tune bar (`-0.5s`, `-0.1s`, `+0.1s`, `+0.5s`, `Set @Line`, `Dur -0.2s`, `Dur +0.2s`).
- **Imported CD+G Edit Mode**: Toggle between safe empty-slot insertion or overwriting original packets when editing existing `.cdg` files.

### Lyric Studio
- **Layout & Paging**: Configure `2`, `3`, or `4` lines per page with **Rolling Swap** (configurable swap delay) or **Page Clear** display modes.
- **Flexible Alignment**: Supports **Left**, **Center**, **Right**, **Alt L/R** (alternating left/right), and **1st L / 2nd R** (first line left, second line right).
- **Karaoke Highlighting & Styling**: Choose **Smooth Wipe** or **Word Snap** fill styles, voice color tagging (Male, Female, Duet), background presets, and customizable text outline thickness and drop shadows.
- **Import & Live Tap-Sync**: Import timed or plain lyrics and tap-sync lines and syllables directly to your audio track.

### Pixel Canvas & Graphics
- **Tile-Aware Drawing Tools**: Draw directly onto the 300×216 CD+G canvas using indexed 16-color palettes, commit graphic layers with transitions, and quickly switch background color presets.
- **Photo-to-CD+G Converter**: Import photos via the Android Photo Picker, choose crop modes and dithering (e.g., Floyd–Steinberg), and quantize to a 16-color CD+G palette.

### Studio Tools & Diagnostics
- **Stage Mode**: Full-screen karaoke performance view with live key transpose (`-6` to `+6` semitones), tempo control (`50%`–`150%`), and optional CRT scanlines.
- **CD+G Doctor & Packet Inspector**: Inspect raw 24-byte CD+G packets and audit per-second subcode packet budgets to avoid hardware player glitches.
- **Batch Maker & Smart Snap**: Batch-process audio/lyric pairs and snap timing markers to detected audio onsets.

### Export Formats
- **`.cdg`** raw CD+G subcode stream
- **`.zip`** MP3+G karaoke archive
- **`.bin` / `.cue`** disc image output
- **`.mp4`** H.264/AAC karaoke video with configurable resolution (`480p`, `720p`, `1080p`), aspect ratio (`16:9`, `4:3`), and frame rate (`29.97`, `30`, `59.94`, `60`, or custom FPS)

---

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt               # Adaptive phone/tablet shell, monitor & transport deck
├── audio/
│   ├── AudioAnalyzer.kt          # Waveform peak extraction & beat onset detection
│   └── PlaybackEngine.kt         # Media3 ExoPlayer & high-speed visual scan clock
├── cdg/
│   ├── CdgColor.kt               # 12-bit RGB444 palette utilities
│   ├── CdgConstants.kt           # CD+G timing, screen & instruction constants
│   ├── CdgDecoder.kt             # CD+G subcode decoder & CdgSnapshotCache
│   ├── CdgEncoder.kt             # CD+G packet encoder
│   └── CdgPacket.kt              # 24-byte CD+G packet model
├── lyrics/                       # LRC/lyric parsers, models & bitmap text rasterizer
├── project/                      # Project models, serializer, CD+G compiler & built-in demo
├── tools/                        # Photo converter, CD+G Doctor, exporter & batch maker
└── ui/
    ├── StudioViewModel.kt        # Centralized MVVM state & compilation pipeline
    ├── components/               # CdgMonitor & reusable UI controls
    ├── screens/                  # Timeline, Canvas, Lyrics, Tools, Export & Stage Mode
    └── theme/                    # Material 3 dark studio theme & colors
```

---

## Tech Stack

- **Language**: Kotlin
- **UI**: Jetpack Compose, Material 3, Adaptive Window Size Classes
- **Architecture**: MVVM (`ViewModel`, `StateFlow`, Kotlin Coroutines & Flow)
- **Audio**: AndroidX Media3 ExoPlayer
- **Testing**: JUnit 4, Robolectric, Compose UI Test (`createAndroidComposeRule`)

---

## Getting Started

### Prerequisites
- Android Studio (latest stable)
- JDK 11 or newer
- Android SDK (compileSdk 36, minSdk 26)

### Build the App
```bash
./gradlew :app:assembleDebug
```

### Run Unit & Robolectric Tests
```bash
./gradlew :app:testDebugUnitTest
```

---

## License

This project is provided as-is for personal and educational use. Feel free to customize the license to fit your repository needs.
