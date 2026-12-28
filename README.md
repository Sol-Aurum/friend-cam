# Friend Cam

Friend Cam is built on [3D Replay Recorder](https://github.com/Zoinkwiz/3d-recorder) by [Zoinkwiz](https://github.com/Zoinkwiz). The scene capture and most of the 3D viewer come from there, and its renderer builds on [HCW Kill Cam](https://github.com/Dextiz/hcw-killcam) by SANDR. This is a separate project, so please don't send either of them bug reports about it.

Watch a friend play from a small window in your own client, about 14 seconds behind them.

![A friend fights a King Scorpion, and Friend Cam shows the same fight a few seconds later](docs/watch-a-friend.gif)

It isn't a video stream. Your friend's plugin sends what is happening around them, and yours draws it from your own game files. That means you can turn and zoom the camera however you like without moving theirs.

![Turning and zooming the camera](docs/move-the-camera.gif)

The camera can sit inside your game:

![A friend's camera in a small window inside the game](docs/inside-your-game.gif)

Or pop it out into its own window, which fits up to six friends:

![Three friends' cameras in one window](docs/several-friends.gif)

## Getting started

You need a relay, a small server that passes the data between you. There is no public one, so someone in your group has to [run it](#running-a-relay).

1. One person presses **Create group** in the side panel and enters the relay's address.
2. They press **Copy invite** and send it to their friends, who paste it under **Enter invite**.
3. Anyone who wants to be watched ticks **Camera** under **Sharing Options**. You can also share your stats, inventory and equipment. Everything is off until you tick it.
4. Press **Watch** next to a friend. The picture takes 15 to 25 seconds to start.

Drag the picture to turn the camera, shift-drag to pan and scroll to zoom. Drag the title bar to move the window and the bottom right corner to resize it.

In the separate window, **Add camera** opens another friend and double-clicking a camera enlarges it.

The plugin's settings have picture quality, sky colour, overlays, and an option to follow your friend's own camera. **Send every** sets how often your own camera sends: every 8 game ticks by default, about 14 seconds behind. At 2 ticks your friends see you about 11 seconds late, at 16 about 19. Everyone can choose their own.

Part of that delay is fixed: your client holds everything for at least 6 seconds before sending it, and for at least 15 in the Wilderness. No setting lowers that. It keeps the data from being useful to a bot, or for scouting in a fight.

If the game gets slow while you watch, lower the resolution first: the picture is drawn by your processor, not your graphics card.

## What you share

Nothing about your game is captured until someone in your group opens your camera. The side panel lists who is watching, and a chat message tells you when someone starts.

While someone watches, they get your position, your camera angle and what a player standing next to you would see: how you look, your health bar, hitsplats, overhead prayer and skull. Your stats, inventory and exact equipment are only sent if you ticked them. Your chat, bank, interfaces and clicks are never sent.

Players near you show up too, as "Adventurer 1", "Adventurer 2" and so on. Their names are not sent.

Sharing pauses on PvP worlds. It does **not** pause in the Wilderness, but there everything is sent at least 15 seconds late.

The invite is the only key to your group. Anyone who has it can join, watch and pick any display name, and a modified client could send data that slows down or crashes whoever is watching it. You can't kick people, so to remove someone, make a new group.

Your client contacts the relay every few seconds while you are in a group, even when you aren't sharing. The relay sees your IP address, when you are connected and how much you send. It also sees which member of a group is watching which, by random IDs rather than names. It can't read names or anything from the game, because those are encrypted with a key made from the join code, which the relay never gets. Your friends can't see your IP address.

## Running a relay

The relay is a single Python file with no dependencies. It keeps recent data in memory and writes nothing to disk.

With Docker, run this in the `relay` folder. It listens on port 8720 on all network interfaces.

```
docker compose up -d --build
```

Or run `python3 relay.py` with Python 3.9 or later. That listens on `127.0.0.1:8720` unless you set `BIND` and `PORT`.

If it can be reached from the internet, put it behind a reverse proxy with HTTPS. Also set `RELAY_GROUPS` to the IDs your groups get from **Copy group ID**, separated by commas, or anyone who finds the relay can use it. A group ID doesn't reveal the join code.

## Building it yourself

You need JDK 11. `./gradlew run` starts a developer client with the plugin, and `./gradlew test` runs the tests (they need `python3`). See [docs/development.md](docs/development.md) for how the code is laid out and what changed from 3D Replay Recorder.

## Credits and licence

Besides 3D Replay Recorder and HCW Kill Cam, Friend Cam uses body colours from [Creator's Kit](https://github.com/ScreteMonge/creators-kit) by ScreteMonge, sky colours from [117 HD](https://github.com/117HD/RLHD), and cache formats from [RuneLite](https://github.com/runelite/runelite).

[BSD 2-Clause](LICENSE). The licences of the projects above are in [LICENSE-3d-recorder](src/main/resources/friendcam/LICENSE-3d-recorder) and [THIRD-PARTY-NOTICES.md](src/main/resources/friendcam/THIRD-PARTY-NOTICES.md).

Not affiliated with Jagex or RuneLite.
