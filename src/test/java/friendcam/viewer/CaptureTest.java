package friendcam.viewer;

import com.google.gson.Gson;
import friendcam.capture.Camera;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.HeadIcon;
import net.runelite.api.Hitsplat;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarPlayerID;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** From the game's own state and events to the footage the viewer draws. */
public class CaptureTest
{
	private final double[] now = {100};
	private final Client client = mock(Client.class);
	private final Player me = mock(Player.class);
	private final WorldView view = mock(WorldView.class);
	private FootageReader reader = new FootageReader(new friendcam.capture.MapSquares((square, file) -> null));
	private Footage footage;
	private Camera camera;

	private static <T> IndexedObjectSet<T> set(List<T> members)
	{
		@SuppressWarnings("unchecked")
		IndexedObjectSet<T> set = mock(IndexedObjectSet.class);
		when(set.iterator()).thenAnswer(call -> members.iterator());
		return set;
	}

	@Before
	public void setup()
	{
		when(view.getSizeX()).thenReturn(104);
		when(view.getSizeY()).thenReturn(104);
		when(view.getBaseX()).thenReturn(3150);
		when(view.getBaseY()).thenReturn(3150);
		film(List.of(), List.of());
		stand(3200);
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(client.getLocalPlayer()).thenReturn(me);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		camera = new Camera(client, new Gson(), (writer, take, number, rows, last) ->
		{
			try
			{
				footage = reader.append(rows);
			}
			catch (java.io.IOException e)
			{
				throw new AssertionError(e);
			}
		}, () -> (long) (now[0] * 1e9));
	}

	private void film(List<NPC> npcs, List<Player> players)
	{
		IndexedObjectSet<NPC> n = set(npcs);
		IndexedObjectSet<Player> p = set(players);
		doReturn(n).when(view).npcs();
		doReturn(p).when(view).players();
	}

	private void stand(int x)
	{
		when(me.getWorldLocation()).thenReturn(new WorldPoint(x, 3200, 0));
		when(me.getLocalLocation()).thenReturn(new LocalPoint((x - 3150) * 128 + 64, 50 * 128 + 64, -1));
	}

	private void tick()
	{
		camera.gameTick(true);
		camera.clientTick();
		now[0] += .6;
	}

	@Test
	public void aStackThatGrowsAndIsTakenIsGone()
	{
		Tile tile = mock(Tile.class);
		when(tile.getWorldLocation()).thenReturn(new WorldPoint(3201, 3200, 0));
		TileItem coins = mock(TileItem.class);
		when(coins.getId()).thenReturn(995);
		tick();
		camera.inScene(c -> c.itemChanged(tile, coins, 5, true));
		tick();
		tick();
		camera.inScene(c -> c.itemChanged(tile, coins, 5, false));
		camera.inScene(c -> c.itemChanged(tile, coins, 8, true));
		tick();
		tick();
		camera.inScene(c -> c.itemChanged(tile, coins, 8, false));
		tick();
		camera.stop("done");
		List<Integer> seen = new ArrayList<>();
		for (double t : new double[]{.3, 1.5, 2.7, 3.5})
		{
			int shown = 0;
			for (List<Footage.Drop> track : footage.scenes.get(0).drops)
			{
				Footage.Drop drop = Footage.at(track, t);
				if (drop != null && drop.end > t)
				{
					shown += drop.quantity;
				}
			}
			seen.add(shown);
		}
		assertEquals(List.of(0, 5, 8, 0), seen);
	}

	@Test
	public void movementIsSampledEveryOtherClientTick()
	{
		tick();
		for (int i = 1; i <= 30; i++)
		{
			when(me.getLocalLocation()).thenReturn(new LocalPoint(50 * 128 + 64 + i * 4, 50 * 128 + 64, -1));
			camera.clientTick();
			now[0] += .02;
		}
		camera.stop("done");
		List<Footage.Sample> motion = footage.scenes.get(0).actors.get("player").motion;
		// The opening one, and half of the thirty.
		assertEquals(16, motion.size());
		assertEquals(3200.5 + 29 * 4 / 128., motion.get(15).x, .001);
	}

	@Test
	public void walkingAddsUpAcrossSceneChanges()
	{
		tick();
		stand(3201);
		tick();
		when(view.isInstance()).thenReturn(true);
		camera.loading();
		stand(3203);
		tick();
		stand(3204);
		tick();
		tick();
		camera.stop("done");
		assertEquals(2, footage.scenes.size());
		assertEquals(3200.5, footage.sceneAt(0).origin(0).x, .001);
		assertEquals(3201.5, footage.sceneAt(.9).origin(.9).x, .001);
		assertTrue(footage.sceneAt(1.5).terrain.instance);
		assertEquals(3203.5, footage.sceneAt(1.2).origin(1.2).x, .001);
		assertEquals(3204.5, footage.sceneAt(2.3).origin(2.3).x, .001);
	}

	@Test
	public void combatShowsOverTheRightHead()
	{
		NPC npc = mock(NPC.class);
		when(npc.getId()).thenReturn(7);
		when(npc.getIndex()).thenReturn(3);
		when(npc.getWorldLocation()).thenReturn(new WorldPoint(3201, 3200, 0));
		when(npc.getLocalLocation()).thenReturn(new LocalPoint(51 * 128 + 64, 50 * 128 + 64, -1));
		when(npc.getHealthRatio()).thenReturn(-1);
		when(npc.getHealthScale()).thenReturn(-1);
		when(me.getOverheadIcon()).thenReturn(HeadIcon.MAGIC);
		when(me.getSkullIcon()).thenReturn(-1);
		film(List.of(npc), List.of());
		tick();
		tick();
		Hitsplat splat = mock(Hitsplat.class);
		when(splat.getAmount()).thenReturn(12);
		when(splat.getHitsplatType()).thenReturn(16);
		when(splat.getDisappearsOnGameCycle()).thenReturn(50);
		camera.inScene(c -> c.hitsplat(npc, splat, me));
		when(npc.getHealthRatio()).thenReturn(20);
		when(npc.getHealthScale()).thenReturn(30);
		when(me.getOverheadIcon()).thenReturn(null);
		tick();
		tick();
		camera.stop("done");
		Footage.Actor goblin = footage.sceneAt(1).actors.get("npc:3"), player = footage.sceneAt(1).actors.get("player");
		assertEquals("only changes are sent", 1, goblin.heads.size());
		assertArrayEquals(new int[]{20, 30, -1, -1, -1, -1}, Footage.at(goblin.heads, 2).at);
		assertEquals(1, goblin.hits.size());
		assertEquals(12, goblin.hits.get(0).amount);
		assertEquals(1, goblin.hits.get(0).end - goblin.hits.get(0).t, .001);
		assertTrue(player.hits.isEmpty());
		assertArrayEquals(new int[]{-1, -1, -1, -1, 440, 2}, Footage.at(player.heads, .1).at);
		assertArrayEquals(new int[]{-1, -1, -1, -1, -1, -1}, Footage.at(player.heads, 2).at);
	}

	private static NPC npc(int index, int x, int size)
	{
		NPC npc = mock(NPC.class);
		when(npc.getId()).thenReturn(7);
		when(npc.getIndex()).thenReturn(index);
		when(npc.getWorldLocation()).thenReturn(new WorldPoint(x, 3200, 0));
		when(npc.getLocalLocation()).thenReturn(new LocalPoint((x - 3150) * 128 + 64, 50 * 128 + 64, -1));
		NPCComposition shape = mock(NPCComposition.class);
		when(shape.getId()).thenReturn(7);
		when(shape.getSize()).thenReturn(size);
		when(npc.getTransformedComposition()).thenReturn(shape);
		return npc;
	}

	private boolean seen(String id, double t)
	{
		Footage.Actor actor = footage.scenes.get(0).actors.get(id);
		return actor != null && actor.sample(t) != null;
	}

	@Test
	public void onlyThoseNearbyAreFilmed()
	{
		// Alone in the picture, so nobody else's pose says that it has gone.
		NPC near = npc(1, 3212, 1);
		film(List.of(near, npc(2, 3213 + 40, 1)), List.of());
		tick();
		tick();
		stand(3199);
		tick();
		tick();
		stand(3200);
		tick();
		tick();
		camera.stop("done");
		assertTrue(seen("npc:1", .7));
		assertFalse("out of reach", seen("npc:1", 1.9));
		assertTrue("back again, without having moved", seen("npc:1", 3.1));
		assertFalse("never near", footage.scenes.get(0).actors.containsKey("npc:2"));
	}

	@Test
	public void aBigOneCountsFromItsNearestTile()
	{
		film(List.of(npc(1, 3184, 5), npc(2, 3183, 5), npc(3, 3213, 5)), List.of());
		tick();
		tick();
		camera.stop("done");
		assertTrue(seen("npc:1", .7));
		assertFalse(footage.scenes.get(0).actors.containsKey("npc:2"));
		assertFalse(footage.scenes.get(0).actors.containsKey("npc:3"));
	}

	@Test
	public void statsAndItemsFollowTheirSwitches()
	{
		when(client.getBoostedSkillLevel(Skill.HITPOINTS)).thenReturn(42);
		when(client.getRealSkillLevel(Skill.HITPOINTS)).thenReturn(99);
		when(client.getEnergy()).thenReturn(7300);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(500);
		ItemContainer bag = mock(ItemContainer.class), worn = mock(ItemContainer.class);
		when(bag.getItems()).thenReturn(new Item[]{new Item(-1, 0), new Item(995, 70)});
		when(worn.getItems()).thenReturn(new Item[]{new Item(1163, 1)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(bag);
		when(client.getItemContainer(InventoryID.WORN)).thenReturn(worn);
		tick();
		tick();
		camera.sharing(true, true, true);
		tick();
		tick();
		camera.sharing(false, true, false);
		tick();
		camera.stop("done");
		assertNull(Footage.at(footage.stats, 1));
		assertArrayEquals(new int[]{42, 99, 0, 0, 73, 50}, Footage.at(footage.stats, 1.3).at);
		int[] items = Footage.at(footage.inventory, 1.3).at;
		assertArrayEquals(new int[]{-1, 0, 995, 70, -1, 0}, Arrays.copyOf(items, 6));
		assertArrayEquals(new int[]{1163, 1, -1, 0}, Arrays.copyOf(Footage.at(footage.equipment, 1.3).at, 4));
		assertEquals("sent once, then cleared", 2, footage.equipment.size());
		assertEquals("sent once, and still shared", 1, footage.inventory.size());
		assertEquals(0, Footage.at(footage.stats, 2.5).at.length);
		assertEquals(0, Footage.at(footage.equipment, 2.5).at.length);
	}

	/** Against RuneLite's own sums for where a place is on the friend's screen. */
	@Test
	public void theFriendsViewIsWhatTheySee()
	{
		int x = 50 * 128 + 64, y = x;
		when(client.isGpu()).thenReturn(true);
		when(client.getViewportWidth()).thenReturn(765);
		when(client.getViewportHeight()).thenReturn(503);
		// As wide an angle as our picture has, so that everything can be compared and not only the middle.
		when(client.getScale()).thenReturn(1067);
		for (int[] look : new int[][]{{200, 150, 900}, {1500, 290, 1400}, {1024, 380, 2000}})
		{
			double yaw = look[0] * Math.PI / 1024, pitch = look[1] * Math.PI / 1024, out = look[2] * Math.cos(pitch);
			when(client.getCameraFpYaw()).thenReturn((float) yaw);
			when(client.getCameraFpPitch()).thenReturn((float) pitch);
			when(client.getCameraFpX()).thenReturn((float) (x + out * Math.sin(yaw)));
			when(client.getCameraFpY()).thenReturn((float) (y - out * Math.cos(yaw)));
			when(client.getCameraFpZ()).thenReturn((float) (-90 - look[2] * Math.sin(pitch)));
			reader = new FootageReader(new friendcam.capture.MapSquares((square, file) -> null));
			for (int i = 0; i < 4; i++)
			{
				tick();
			}
			camera.stop("done");
			Viewpoint view = footage.viewAt(2);
			assertEquals(look[0], view.yaw, 1);
			assertEquals(look[1], view.pitch, 1);
			Raster raster = new Raster();
			raster.reset(new java.awt.image.BufferedImage(704, 396, java.awt.image.BufferedImage.TYPE_INT_RGB),
				x / 128f, y / 128f, 90, view.yaw, view.pitch, view.distance);
			for (int[] step : new int[][]{{0, 0}, {300, 0}, {0, 300}, {-200, 150}})
			{
				net.runelite.api.Point theirs = net.runelite.api.Perspective.localToCanvas(client, x + step[0],
					y + step[1], 0);
				float[] ours = raster.project(x + step[0], y + step[1], 0);
				assertEquals((theirs.getX() - 765 / 2.0) / 503, (ours[0] - 352) / 396, .004);
				assertEquals((theirs.getY() - 503 / 2.0) / 503, (ours[1] - 198) / 396, .004);
			}
			assertEquals(look[2], view.distance, 5);
		}
		when(client.getScale()).thenReturn(1067 / 2);
		reader = new FootageReader(new friendcam.capture.MapSquares((square, file) -> null));
		for (int i = 0; i < 4; i++)
		{
			tick();
		}
		camera.stop("done");
		assertEquals("zoomed out by half is as good as twice as far", 4000, footage.viewAt(2).distance, 15);
	}

	@Test
	public void aTransformedNpcKeepsItsFormInTheNextScene()
	{
		NPC npc = mock(NPC.class);
		NPCComposition shown = mock(NPCComposition.class);
		when(shown.getId()).thenReturn(21);
		when(npc.getId()).thenReturn(7);
		when(npc.getIndex()).thenReturn(3);
		when(npc.getTransformedComposition()).thenReturn(shown);
		when(npc.getWorldLocation()).thenReturn(new WorldPoint(3201, 3200, 0));
		when(npc.getLocalLocation()).thenReturn(new LocalPoint(51 * 128 + 64, 50 * 128 + 64, -1));
		film(Arrays.asList(npc), List.of());
		tick();
		tick();
		when(view.isInstance()).thenReturn(true);
		camera.loading();
		tick();
		tick();
		camera.stop("done");
		assertEquals(2, footage.scenes.size());
		for (double t : new double[]{.3, 1.5})
		{
			assertEquals(21, footage.sceneAt(t).actors.get("npc:3").sample(t).npcId);
		}
	}
}
