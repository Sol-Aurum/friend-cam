# Development

`./gradlew run` starts a developer client with the plugin. To log in with a Jagex account, see [Using Jagex Accounts](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts).

`./gradlew test` runs the tests. Two of them talk to the real [relay](https://github.com/Sol-Aurum/friend-cam-relay) and need `python3`. Clone it next to this repository as `friend-cam-relay`, or set `FRIENDCAM_RELAY` to its folder. Without it those two are skipped.

## Layout

| Part | Does |
|---|---|
| `capture/Camera` | Captures in three-minute takes, cut into chunks of 8 game ticks, or 2 to 16 as set. Each chunk says how long the next will be. Each take starts with the whole scene. |
| `capture/MapSquares` | Lists the scenery in the game's own map files. The camera names the map squares and their checksums and sends only what differs. The viewer fills in the rest with the same code. If its files are missing or different, it says so in its next beat, and the camera starts a take with everything in it. Instances are always sent in full. |
| `Relay`, `GroupKey` | Encrypt, upload and download chunks. |
| `capture/Movement` | The short form of movement, for both sides. Sampled 25 times a second; the viewer fills in between. |
| `Watcher` | Fetches one friend's chunks in order, asking the relay only when the next is due. |
| `LivePopup` | Says who just started sharing, with a button to watch them. |
| `viewer/LiveViewer`, `viewer/LiveClock` | Buffer one chunk and about three seconds more, and play them. |
| `viewer/Room` | The separate window. |

## Changes from 3D Replay Recorder

Based on version 0.9.1, commit 860b171. HCW Kill Cam code is from 1.1.2.

- New: `Camera`, `ChunkWriter`, `MapSquares`, `Movement`, `LiveViewer`, `LiveClock`, `Picture`, `Room`, `SceneryLight`, `Hud`, `Sprites`, `WallOffset`, and everything outside `capture` and `viewer`.
- Renamed: `MccrSession` to `TakeClock`, `OsrsCapture` to `SceneCapture`, `Recording` to `Footage`, `RecordingReader` to `FootageReader`, `FloatingPlayer` to `FramePainter`, `ReplayCamera` to `Viewpoint`, `ReplayAnimation` to `Animations`. `Actors`, `Boat`, `FaceOrder`, `Floor`, `Mesh`, `Raster` and `WorldEffects` lost their `Replay` prefix.
- Capture writes a smaller format without chat, clicks, interfaces, loot, fights or sounds, and adds health bars, hitsplats, overhead icons, stats, items and the camera angle.
- Reading works on live data as it arrives instead of files.
- Rendering adds draw distance, any picture size, a frame rate limit, multi-core drawing, sloped and blended scenery, wall decoration offsets and lower floors.
- The window has live controls instead of a timeline.
