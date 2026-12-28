# Development

`./gradlew run` starts a developer client with the plugin. To log in with a Jagex account, see [Using Jagex Accounts](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts).

`./gradlew test` runs the plugin tests. `python3 -m unittest` in `relay/` runs the relay tests.

## Layout

| Part | Does |
|---|---|
| `capture/Camera` | Captures in three-minute takes, cut into chunks of 8 game ticks, or 2 to 16 as set. Each chunk says how long the next will be. Each take starts with the whole scene. |
| `Relay`, `GroupKey` | Encrypt, upload and download chunks. |
| `Watcher` | Fetches one friend's chunks in order. |
| `viewer/LiveViewer`, `viewer/LiveClock` | Buffer one chunk and about three seconds more, and play them. |
| `viewer/Room` | The separate window. |

## Changes from 3D Replay Recorder

Based on version 0.9.1, commit 860b171. HCW Kill Cam code is from 1.1.2.

- New: `Camera`, `ChunkWriter`, `LiveViewer`, `LiveClock`, `Picture`, `Room`, `SceneryLight`, `Hud`, `Sprites`, `WallOffset`, and everything outside `capture` and `viewer`.
- Renamed: `MccrSession` to `TakeClock`, `OsrsCapture` to `SceneCapture`, `Recording` to `Footage`, `RecordingReader` to `FootageReader`, `FloatingPlayer` to `FramePainter`, `ReplayCamera` to `Viewpoint`, `ReplayAnimation` to `Animations`. `Actors`, `Boat`, `FaceOrder`, `Floor`, `Mesh`, `Raster` and `WorldEffects` lost their `Replay` prefix.
- Capture writes a smaller format without chat, clicks, interfaces, loot, fights or sounds, and adds health bars, hitsplats, overhead icons, stats, items and the camera angle.
- Reading works on live data as it arrives instead of files.
- Rendering adds draw distance, any picture size, a frame rate limit, multi-core drawing, sloped and blended scenery, wall decoration offsets and lower floors.
- The window has live controls instead of a timeline.
