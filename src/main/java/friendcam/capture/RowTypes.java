// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.capture;

/** Row types the capture writes and the viewer reads back; the rest are written as literals where they are made. */
public final class RowTypes
{
	public static final String HEADER = "friendcam.header", SCENE = "friendcam.scene",
		LIFECYCLE = "friendcam.lifecycle";
	public static final String PRESENCE = "presence", POSITION = "player.position";
	public static final String POSES = "osrs.poses", MOTION = "osrs.motion", APPEARANCE = "osrs.appearance";
	public static final String OBJECT = "osrs.object", REGION = "osrs.region";
	public static final String GROUND = "osrs.ground";
	/** Which map squares to take the scenery from, and which of their objects not to. */
	public static final String MAP = "friendcam.map";
	/** A Sailing boat's own scene, in its own tiles: objects and ground when they change, "gone" when it unloads. */
	public static final String BOAT = "osrs.boat";

	/** What is over heads: health bars, prayers and skulls when they change; hitsplats as they land. */
	public static final String HEADS = "friendcam.heads", HIT = "friendcam.hit";
	/** Where the player's own camera is. */
	public static final String VIEW = "friendcam.view";
	/** Only sent when the player shares them. An empty one means they stopped. */
	public static final String STATS = "friendcam.stats", INVENTORY = "friendcam.inventory",
		EQUIPMENT = "friendcam.equipment";

	private RowTypes()
	{
	}
}
