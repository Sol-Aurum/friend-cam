package friendcam.viewer;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import friendcam.capture.Camera;
import friendcam.capture.GroundRows;
import friendcam.capture.MapSquares;
import friendcam.capture.RowTypes;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import net.runelite.api.Client;
import net.runelite.api.DecorativeObject;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.GroundObject;
import net.runelite.api.IndexDataBase;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Player;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.OverlayManager;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Scenery the viewer takes from its own game files has to come out the same as scenery that was sent. */
public class MapTest
{
	/** Map square 50, 50, where the scene lies too. */
	private static final int SQUARE = 50 << 8 | 50, BASE = 3200, TREE = 1276, WALL = 1902, DOOR = 11773, PLANT = 40_000,
		LAMP = 5000, PAVING = 700, LADDER = 16683;
	private final double[] now = {100};
	private final Client host = mock(Client.class), friend = mock(Client.class);
	private final WorldView view = mock(WorldView.class);
	private final Scene scene = mock(Scene.class);
	private final Tile[][][] tiles = new Tile[4][GroundRows.SIZE][GroundRows.SIZE];
	private final Map<Integer, byte[]> files = new HashMap<>();
	private final List<List<JsonObject>> sent = new ArrayList<>();
	private final List<Long> takes = new ArrayList<>();
	private Camera camera;

	private static void step(ByteArrayOutputStream out, int value)
	{
		if (value >= 128)
		{
			out.write((value + 32768) >> 8);
		}
		out.write(value);
	}

	/** Each object: id, plane, x, y, type, orientation. By ID, then by place. */
	private static byte[] objects(int[]... all)
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		int id = -1, at = 0;
		for (int[] o : all)
		{
			if (o[0] != id)
			{
				if (id >= 0)
				{
					out.write(0);
				}
				int more = o[0] - id;
				for (; more >= 32767; more -= 32767)
				{
					step(out, 32767);
				}
				step(out, more);
				id = o[0];
				at = 0;
			}
			int here = o[1] << 12 | o[2] << 6 | o[3];
			step(out, here - at + 1);
			at = here;
			out.write(o[4] << 2 | o[5]);
		}
		out.write(0);
		out.write(0);
		return out.toByteArray();
	}

	/** Flat, with one bridge tile. */
	private static byte[] terrain(int bridgeX, int bridgeY)
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (int tile = 0; tile < 4 * 4096; tile++)
		{
			if (tile == (1 << 12 | bridgeX << 6 | bridgeY))
			{
				out.write(0);
				out.write(49 + 2);
			}
			out.write(0);
			out.write(0);
		}
		return out.toByteArray();
	}

	private Tile tile(int plane, int x, int y)
	{
		if (tiles[plane][x][y] == null)
		{
			tiles[plane][x][y] = mock(Tile.class);
			when(tiles[plane][x][y].getWorldLocation()).thenReturn(new WorldPoint(BASE + x, BASE + y, plane));
		}
		return tiles[plane][x][y];
	}

	private static TileObject put(Tile tile, int id, int type, int orientation)
	{
		int config = type | orientation << 6;
		if (type < 4)
		{
			WallObject wall = mock(WallObject.class);
			when(wall.getId()).thenReturn(id);
			when(wall.getConfig()).thenReturn(config);
			when(tile.getWallObject()).thenReturn(wall);
			return wall;
		}
		if (type < 9)
		{
			DecorativeObject decoration = mock(DecorativeObject.class);
			when(decoration.getId()).thenReturn(id);
			when(decoration.getConfig()).thenReturn(config);
			when(tile.getDecorativeObject()).thenReturn(decoration);
			return decoration;
		}
		if (type == 22)
		{
			GroundObject ground = mock(GroundObject.class);
			when(ground.getId()).thenReturn(id);
			when(ground.getConfig()).thenReturn(config);
			when(tile.getGroundObject()).thenReturn(ground);
			return ground;
		}
		GameObject object = mock(GameObject.class);
		when(object.getId()).thenReturn(id);
		when(object.getConfig()).thenReturn(config);
		when(tile.getGameObjects()).thenReturn(new GameObject[]{object});
		return object;
	}

	private static void serve(Client client, Map<Integer, byte[]> files)
	{
		IndexDataBase maps = mock(IndexDataBase.class);
		when(maps.loadData(anyInt(), anyInt())).thenAnswer(call ->
			files.get((int) call.getArgument(0) * 2 + (int) call.getArgument(1)));
		when(client.getIndex(5)).thenReturn(maps);
	}

	@Before
	public void setup()
	{
		files.put(SQUARE * 2, terrain(20, 20));
		files.put(SQUARE * 2 + 1, objects(
			new int[]{PAVING, 0, 20, 20, 22, 0},
			new int[]{TREE, 0, 5, 5, 10, 1}, new int[]{TREE, 0, 6, 5, 10, 2}, new int[]{TREE, 0, 60, 63, 10, 0},
			new int[]{WALL, 0, 30, 30, 0, 3}, new int[]{WALL, 1, 20, 20, 2, 1}, new int[]{WALL, 2, 31, 30, 0, 3},
			new int[]{LAMP, 0, 30, 30, 5, 2},
			new int[]{DOOR, 0, 33, 30, 0, 0},
			new int[]{LADDER, 0, 12, 12, 10, 0},
			new int[]{PLANT, 0, 9, 9, 10, 0}));
		// What the game shows: a tree was cut, the door is open, the plant has grown, and someone lit a fire.
		put(tile(0, 5, 5), TREE, 10, 1);
		put(tile(0, 60, 63), TREE, 10, 0);
		put(tile(0, 30, 30), WALL, 0, 3);
		put(tile(0, 30, 30), LAMP, 5, 2);
		put(tile(2, 31, 30), WALL, 0, 3);
		put(tile(0, 33, 30), DOOR, 0, 1);
		put(tile(0, 12, 12), LADDER, 10, 0);
		put(tile(0, 9, 9), PLANT, 10, 0);
		put(tile(0, 40, 40), 26185, 10, 0);
		ObjectComposition plant = mock(ObjectComposition.class), grown = mock(ObjectComposition.class);
		when(plant.getImpostorIds()).thenReturn(new int[]{1, 2});
		when(plant.getImpostor()).thenReturn(grown);
		when(grown.getId()).thenReturn(8000);
		when(host.getObjectDefinition(PLANT)).thenReturn(plant);
		// The deck of the bridge is on the lowest floor, and what it hides hangs below it.
		put(tile(0, 20, 20), WALL, 2, 1);
		Tile below = mock(Tile.class);
		put(below, PAVING, 22, 0);
		when(tile(0, 20, 20).getBridge()).thenReturn(below);
		byte[][][] settings = new byte[4][GroundRows.SIZE][GroundRows.SIZE];
		settings[1][20][20] = 2;
		when(view.getTileSettings()).thenReturn(settings);

		Player me = mock(Player.class);
		when(me.getWorldLocation()).thenReturn(new WorldPoint(BASE + 30, BASE + 30, 0));
		when(me.getLocalLocation()).thenReturn(new LocalPoint(30 * 128 + 64, 30 * 128 + 64, -1));
		IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
		when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
		doReturn(empty).when(view).npcs();
		doReturn(empty).when(view).players();
		when(view.getScene()).thenReturn(scene);
		when(scene.getTiles()).thenReturn(tiles);
		when(view.getSizeX()).thenReturn(GroundRows.SIZE);
		when(view.getSizeY()).thenReturn(GroundRows.SIZE);
		when(view.getBaseX()).thenReturn(BASE);
		when(view.getBaseY()).thenReturn(BASE);
		for (Client client : new Client[]{host, friend})
		{
			when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
			serve(client, files);
		}
		when(host.getTopLevelWorldView()).thenReturn(view);
		when(host.getLocalPlayer()).thenReturn(me);
		when(friend.getCanvasWidth()).thenReturn(765);
		when(friend.getCanvasHeight()).thenReturn(503);
		film();
	}

	private void film()
	{
		sent.clear();
		takes.clear();
		camera = new Camera(host, new Gson(), (writer, take, number, rows, last) ->
		{
			sent.add(rows);
			takes.add(take);
		}, () -> (long) (now[0] * 1e9));
		camera.every(2);
	}

	private void ticks(int count)
	{
		for (int i = 0; i < count; i++)
		{
			camera.gameTick(true);
			camera.clientTick();
			now[0] += .6;
		}
	}

	private long rows(String type)
	{
		return sent.stream().flatMap(List::stream).filter(row -> row.get("type").getAsString().equals(type)).count();
	}

	/** All that stands at a moment, as the viewer sees it. */
	private String shown(double t) throws Exception
	{
		FootageReader reader = new FootageReader(MapSquares.of(friend));
		Footage footage = null;
		for (List<JsonObject> rows : sent)
		{
			footage = reader.append(rows);
		}
		TreeSet<String> all = new TreeSet<>();
		for (List<Footage.Scenery> track : footage.scenes.get(0).objects.values())
		{
			Footage.Scenery object = Footage.at(track, t);
			if (object != null && object.present)
			{
				all.add(object.key());
			}
		}
		return all.toString();
	}

	@Test
	public void itComesOutTheSame() throws Exception
	{
		TileObject tree = tiles[0][5][5].getGameObjects()[0];
		String[] before = new String[2], after = new String[2];
		long[] objects = new long[2];
		for (int whole = 0; whole < 2; whole++)
		{
			film();
			camera.whole(whole == 1);
			ticks(3);
			camera.inScene(c -> c.objectChanged(tiles[0][5][5], tree, false));
			ticks(3);
			camera.inScene(c -> c.objectChanged(tiles[0][5][5], tree, true));
			camera.stop("done");
			assertEquals(1 - whole, rows(RowTypes.MAP));
			before[whole] = shown(1);
			after[whole] = shown(3);
			objects[whole] = sent.get(0).stream().filter(row -> row.get("type").getAsString().equals(RowTypes.OBJECT))
				.mapToLong(row -> row.getAsJsonObject("payload").getAsJsonArray("objects").size()).sum();
		}
		assertEquals(before[1], before[0]);
		assertEquals(after[1], after[0]);
		assertNotEquals("the tree was cut", before[0], after[0]);
		assertEquals("all of it: " + before[1], 11, before[1].split(",").length);
		assertArrayEquals("only the door, the plant and the fire are sent", new long[]{3, 11}, objects);
	}

	@Test
	public void anInstanceIsSentInFull()
	{
		when(view.isInstance()).thenReturn(true);
		ticks(3);
		assertEquals(0, rows(RowTypes.MAP));
	}

	@Test
	public void askingForAllOfItStartsANewTake()
	{
		ticks(3);
		camera.whole(false);
		ticks(3);
		assertEquals(1, takes.stream().distinct().count());
		camera.whole(true);
		ticks(3);
		camera.whole(true);
		ticks(3);
		assertEquals(2, takes.stream().distinct().count());
		assertEquals("only in the first", 1, rows(RowTypes.MAP));
	}

	private LiveViewer watch()
	{
		return new LiveViewer(friend, mock(OverlayManager.class), mock(MouseManager.class), "Bob",
			mock(LiveViewer.Frame.class), new Room(null, null),
			() -> new Picture(Picture.Resolution.LOW, Picture.Distance.NEAR, 50), () -> { },
			() -> (long) (now[0] * 1e9));
	}

	@Test
	public void theViewerWaitsForTheGameToFetchTheMap() throws Exception
	{
		ticks(3);
		Map<Integer, byte[]> theirs = new HashMap<>();
		serve(friend, theirs);
		LiveViewer viewer = watch();
		viewer.chunk(1, sent.get(0), false);
		viewer.tick();
		now[0] += 3;
		viewer.tick();
		assertFalse("still fetching", viewer.whole());
		theirs.putAll(files);
		viewer.tick();
		now[0] += 20;
		viewer.tick();
		assertFalse(viewer.whole());
		viewer.close();
	}

	@Test
	public void withoutTheMapTheViewerAsksForAllOfIt() throws Exception
	{
		ticks(3);
		serve(friend, Map.of());
		LiveViewer viewer = watch();
		viewer.chunk(1, sent.get(0), false);
		viewer.tick();
		assertFalse(viewer.whole());
		now[0] += 9;
		viewer.tick();
		assertTrue("the game never fetched it", viewer.whole());
		viewer.close();
	}

	@Test
	public void anotherVersionOfTheMapIsNotUsed() throws Exception
	{
		ticks(3);
		Map<Integer, byte[]> theirs = new HashMap<>(files);
		theirs.put(SQUARE * 2 + 1, objects(new int[]{TREE, 0, 1, 1, 10, 0}));
		serve(friend, theirs);
		LiveViewer viewer = watch();
		viewer.chunk(1, sent.get(0), false);
		viewer.tick();
		assertTrue(viewer.whole());
		assertFalse("nothing made up from the wrong map", shown(1).contains(":" + TREE + ":"));
		viewer.close();
	}

	@Test
	public void nonsenseIsTurnedDown()
	{
		int hash = new MapSquares((square, file) -> files.get(square * 2 + file)).hash(SQUARE);
		String many = String.join(",", Collections.nCopies(10, SQUARE + "," + hash));
		List<String> payloads = List.of("{'squares':[" + many + "]}", "{'squares':[" + SQUARE + "]}",
			"{'squares':['x','y']}", "{'squares':[" + SQUARE + "," + hash + "],'without':['x']}");
		for (String payload : payloads)
		{
			FootageReader reader = new FootageReader(MapSquares.of(friend));
			List<JsonObject> rows = new ArrayList<>();
			for (String row : List.of("{'type':'friendcam.header','format':'friendcam/4','game':'osrs'}",
				"{'type':'friendcam.map','elapsed_s':1,'payload':" + payload + "}"))
			{
				rows.add(new com.google.gson.JsonParser().parse(row.replace('\'', '"')).getAsJsonObject());
			}
			assertThrows(payload, java.io.IOException.class, () -> reader.append(rows));
		}
	}
}
