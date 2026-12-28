package friendcam;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/** Starts a developer client with the plugin loaded. */
public class FriendCamDev
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(FriendCamPlugin.class);
		RuneLite.main(args);
	}
}
