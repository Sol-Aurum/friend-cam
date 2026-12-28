package friendcam.capture;

import com.google.gson.Gson;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;
import java.io.ByteArrayInputStream;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Films a crowd and reads everything that would be sent. */
public class PrivacyTest
{
	private static <T> void of(IndexedObjectSet<T> set, T member)
	{
		when(set.iterator()).thenAnswer(call -> Arrays.asList(member).iterator());
	}

	private static Player player(String name, int x)
	{
		Player player = mock(Player.class);
		when(player.getName()).thenReturn(name);
		when(player.getWorldLocation()).thenReturn(new WorldPoint(x, 3200, 0));
		when(player.getLocalLocation()).thenReturn(new LocalPoint(6400, 6400, -1));
		when(player.getHealthRatio()).thenReturn(17);
		when(player.getHealthScale()).thenReturn(30);
		when(player.getCombatLevel()).thenReturn(126);
		PlayerComposition look = mock(PlayerComposition.class);
		when(look.getEquipmentIds()).thenReturn(new int[]{777});
		when(player.getPlayerComposition()).thenReturn(look);
		return player;
	}

	@Test
	@SuppressWarnings("unchecked")
	public void noNamesChatOrUnsharedNumbersLeaveTheClient() throws Exception
	{
		double[] now = {100};
		Player me = player("Secret Me", 3200), stranger = player("Stranger Bob", 3202);
		when(me.getInteracting()).thenReturn(stranger);
		NPC goblin = mock(NPC.class);
		when(goblin.getName()).thenReturn("Goblin");
		when(goblin.getId()).thenReturn(3031);
		when(goblin.getWorldLocation()).thenReturn(new WorldPoint(3201, 3200, 0));
		when(goblin.getLocalLocation()).thenReturn(new LocalPoint(6528, 6400, -1));
		WorldView view = mock(WorldView.class);
		when(view.getBaseX()).thenReturn(3150);
		when(view.getBaseY()).thenReturn(3150);
		when(view.getSizeX()).thenReturn(104);
		when(view.getSizeY()).thenReturn(104);
		IndexedObjectSet<NPC> npcs = mock(IndexedObjectSet.class);
		IndexedObjectSet<Player> players = mock(IndexedObjectSet.class);
		of(npcs, goblin);
		of(players, stranger);
		doReturn(npcs).when(view).npcs();
		doReturn(players).when(view).players();
		Client client = mock(Client.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(client.getLocalPlayer()).thenReturn(me);
		when(client.getBoostedSkillLevel(any())).thenReturn(8642);
		ItemContainer bag = mock(ItemContainer.class);
		when(bag.getItems()).thenReturn(new Item[]{new Item(97531, 1)});
		when(client.getItemContainer(anyInt())).thenReturn(bag);
		StringBuilder sent = new StringBuilder();
		Camera camera = new Camera(client, new Gson(), (writer, take, number, rows, last) ->
		{
			try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(writer.pack(rows))))
			{
				sent.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
			}
			catch (java.io.IOException e)
			{
				throw new AssertionError(e);
			}
		}, () -> (long) (now[0] * 1e9));
		for (int tick = 0; tick < 10; tick++)
		{
			camera.gameTick(true);
			for (int i = 0; i < 30; i++)
			{
				now[0] += .02;
				camera.clientTick();
			}
		}
		camera.stop("done");
		String text = sent.toString().toLowerCase();
		assertTrue("the NPC is filmed: " + text, text.contains("3031"));
		assertTrue("the other player is filmed", text.contains("player:adventurer-1") && text.contains("777"));
		for (String secret : new String[]{"secret me", "stranger", "bob", "health", "combat", "interacting",
				"inventory", "prayer", "chat", "session", "account", "8642", "97531", "friendcam.stats",
				"friendcam.inventory", "friendcam.equipment"})
		{
			assertFalse(secret, text.contains(secret));
		}
		assertTrue("health bars are filmed", text.contains(",17,30"));
	}
}
