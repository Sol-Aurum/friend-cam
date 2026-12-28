package friendcam;

import friendcam.capture.Camera;
import friendcam.viewer.Picture;
import java.awt.Rectangle;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

@ConfigGroup(FriendCamConfig.GROUP)
public interface FriendCamConfig extends Config
{
	String GROUP = "friendcam";
	String SHARE = "share", CODE = "joinCode", RELAY = "relay", POP_OUT = "popOut";
	String SHARE_STATS = "shareStats", SHARE_INVENTORY = "shareInventory", SHARE_EQUIPMENT = "shareEquipment";

	// What is shared is chosen in the side panel, where the rest can depend on the camera.

	@ConfigItem(
		keyName = SHARE,
		name = "",
		description = "",
		hidden = true)
	default boolean share()
	{
		return false;
	}

	@ConfigItem(
		keyName = SHARE,
		name = "",
		description = "")
	void setShare(boolean share);

	@ConfigItem(
		keyName = SHARE_STATS,
		name = "",
		description = "",
		hidden = true)
	default boolean shareStats()
	{
		return false;
	}

	@ConfigItem(
		keyName = SHARE_STATS,
		name = "",
		description = "")
	void setShareStats(boolean share);

	@ConfigItem(
		keyName = SHARE_INVENTORY,
		name = "",
		description = "",
		hidden = true)
	default boolean shareInventory()
	{
		return false;
	}

	@ConfigItem(
		keyName = SHARE_INVENTORY,
		name = "",
		description = "")
	void setShareInventory(boolean share);

	@ConfigItem(
		keyName = SHARE_EQUIPMENT,
		name = "",
		description = "",
		hidden = true)
	default boolean shareEquipment()
	{
		return false;
	}

	@ConfigItem(
		keyName = SHARE_EQUIPMENT,
		name = "",
		description = "")
	void setShareEquipment(boolean share);

	@ConfigItem(
		keyName = RELAY,
		name = "Relay address",
		position = 1,
		description = "The server that passes the picture on, run by someone in your group. Everyone needs the same one. An invite fills it in.")
	default String relay()
	{
		return "";
	}

	@ConfigItem(
		keyName = RELAY,
		name = "",
		description = "")
	void setRelay(String address);

	@ConfigItem(
		keyName = CODE,
		name = "Join code",
		position = 2,
		secret = true,
		description = "Your group. Anyone who has this code can join it.")
	default String joinCode()
	{
		return "";
	}

	@ConfigItem(
		keyName = CODE,
		name = "",
		description = "")
	void setJoinCode(String code);

	@Range(
		min = Camera.LEAST,
		max = Camera.MOST)
	@Units(Units.TICKS)
	@ConfigItem(
		keyName = "updateTicks",
		name = "Send every",
		position = 3,
		description = "How often your own camera sends, in game ticks. Friends see you about 11 seconds late at 2 ticks, 14 at 8 and 19 at 16, and about 10 seconds more in the Wilderness. At least 6 seconds of that, or 15 in the Wilderness, always passes before anything is sent.")
	default int updateTicks()
	{
		return Camera.USUAL;
	}

	@ConfigItem(
		keyName = "popup",
		name = "Live popup",
		position = 4,
		description = "Shows a popup with a Watch button for 15 seconds when someone in your group starts sharing their camera.")
	default boolean popup()
	{
		return true;
	}

	@ConfigSection(
		name = "Picture",
		description = "How your friends' cameras are drawn on your screen. It changes nothing for them.",
		position = 5)
	String PICTURE = "picture";

	@ConfigItem(
		keyName = "resolution",
		name = "Resolution",
		position = 1,
		section = PICTURE,
		description = "Sharper needs more processor. If the picture gets jerky, go lower.")
	default Picture.Resolution resolution()
	{
		return Picture.Resolution.NORMAL;
	}

	@ConfigItem(
		keyName = "distance",
		name = "Draw distance",
		position = 2,
		section = PICTURE,
		description = "How far around your friend the world is drawn.")
	default Picture.Distance distance()
	{
		return Picture.Distance.NORMAL;
	}

	@Range(
		min = 5,
		max = 50)
	@ConfigItem(
		keyName = "fps",
		name = "Max frame rate",
		position = 3,
		section = PICTURE,
		description = "Frames a second, 5 to 50.")
	default int fps()
	{
		return 50;
	}

	// Not "sky": that key may still hold a choice that is gone.
	@ConfigItem(
		keyName = "skyColor",
		name = "Sky",
		position = 4,
		section = PICTURE,
		description = "The colour behind everything. The presets are 117 HD's.")
	default Picture.Sky sky()
	{
		return Picture.Sky.BLACK;
	}

	@ConfigItem(
		keyName = "view",
		name = "Camera",
		position = 5,
		section = PICTURE,
		description = "Friend's view turns and zooms with your friend's own camera. Move it yourself to look around, and press Follow friend to go back.")
	default Picture.View view()
	{
		return Picture.View.FREE;
	}

	@ConfigSection(
		name = "Overlays",
		description = "What is drawn over the picture. Stats, inventory and equipment only show if your friend shares them.",
		position = 6)
	String OVERLAYS = "overlays";

	@ConfigItem(
		keyName = "combat",
		name = "Combat details",
		position = 1,
		section = OVERLAYS,
		description = "Health bars, hitsplats, overhead prayers and skulls.")
	default boolean combat()
	{
		return true;
	}

	@Range(
		min = 50,
		max = 300)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "overlaySize",
		name = "Overlay size",
		position = 2,
		section = OVERLAYS,
		description = "Size of the stats, inventory and equipment. They stop growing where they would cover each other: put them in different corners for more room.")
	default int overlaySize()
	{
		return 100;
	}

	@ConfigItem(
		keyName = "hitpoints",
		name = "Hitpoints",
		position = 3,
		section = OVERLAYS,
		description = "Your friend's hitpoints.")
	default boolean hitpoints()
	{
		return true;
	}

	@ConfigItem(
		keyName = "prayer",
		name = "Prayer",
		position = 4,
		section = OVERLAYS,
		description = "Your friend's prayer points.")
	default boolean prayer()
	{
		return true;
	}

	@ConfigItem(
		keyName = "run",
		name = "Run energy",
		position = 5,
		section = OVERLAYS,
		description = "Your friend's run energy.")
	default boolean run()
	{
		return true;
	}

	@ConfigItem(
		keyName = "special",
		name = "Special attack",
		position = 6,
		section = OVERLAYS,
		description = "Your friend's special attack energy.")
	default boolean special()
	{
		return true;
	}

	@ConfigItem(
		keyName = "statsCorner",
		name = "Stats corner",
		position = 7,
		section = OVERLAYS,
		description = "Where the stats go. Beside the inventory or equipment if they share a corner.")
	default Picture.Corner statsCorner()
	{
		return Picture.Corner.TOP_LEFT;
	}

	@ConfigItem(
		keyName = "inventory",
		name = "Inventory",
		position = 8,
		section = OVERLAYS,
		description = "Your friend's inventory.")
	default boolean inventory()
	{
		return true;
	}

	@ConfigItem(
		keyName = "inventoryCorner",
		name = "Inventory corner",
		position = 9,
		section = OVERLAYS,
		description = "Where the inventory goes.")
	default Picture.Corner inventoryCorner()
	{
		return Picture.Corner.BOTTOM_RIGHT;
	}

	@ConfigItem(
		keyName = "equipment",
		name = "Equipment",
		position = 10,
		section = OVERLAYS,
		description = "What your friend wears.")
	default boolean equipment()
	{
		return true;
	}

	@ConfigItem(
		keyName = "equipmentCorner",
		name = "Equipment corner",
		position = 11,
		section = OVERLAYS,
		description = "Where the equipment goes. Stacked with the inventory if they share a corner.")
	default Picture.Corner equipmentCorner()
	{
		return Picture.Corner.BOTTOM_RIGHT;
	}

	@ConfigItem(
		keyName = POP_OUT,
		name = "Open in own window",
		position = 6,
		description = "Open cameras in a separate window that you can put on another monitor. Up to 6 friends fit in it together. The buttons on the camera change this too.")
	default boolean popOut()
	{
		return false;
	}

	@ConfigItem(
		keyName = POP_OUT,
		name = "",
		description = "")
	void setPopOut(boolean out);

	@ConfigItem(
		keyName = "popOutBounds",
		name = "",
		description = "",
		hidden = true)
	default Rectangle popOutBounds()
	{
		return null;
	}

	@ConfigItem(
		keyName = "popOutBounds",
		name = "",
		description = "")
	void setPopOutBounds(Rectangle bounds);

	@ConfigItem(
		keyName = "window",
		name = "",
		description = "",
		hidden = true)
	default Rectangle window()
	{
		return null;
	}

	@ConfigItem(
		keyName = "window",
		name = "",
		description = "")
	void setWindow(Rectangle window);

	@ConfigItem(
		keyName = "cameraView",
		name = "",
		description = "",
		hidden = true)
	default String cameraView()
	{
		return "";
	}

	@ConfigItem(
		keyName = "cameraView",
		name = "",
		description = "")
	void setCameraView(String view);
}
