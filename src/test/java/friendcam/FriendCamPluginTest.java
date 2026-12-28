package friendcam;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.overlay.OverlayManager;
import friendcam.viewer.LiveViewer;
import friendcam.viewer.Picture;
import friendcam.viewer.Room;
import okhttp3.OkHttpClient;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class FriendCamPluginTest
{
	private final FriendCamPlugin plugin = new FriendCamPlugin();
	private final FriendCamConfig config = mock(FriendCamConfig.class);
	private final Client client = mock(Client.class);

	private void set(String field, Object value) throws Exception
	{
		java.lang.reflect.Field f = FriendCamPlugin.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(plugin, value);
	}

	@Before
	public void start() throws Exception
	{
		when(config.joinCode()).thenReturn("");
		when(config.relay()).thenReturn("");
		when(config.resolution()).thenReturn(Picture.Resolution.NORMAL);
		when(config.distance()).thenReturn(Picture.Distance.NORMAL);
		when(config.fps()).thenReturn(50);
		when(config.overlaySize()).thenReturn(100);
		set("client", client);
		set("clientThread", mock(ClientThread.class));
		set("toolbar", mock(ClientToolbar.class));
		set("overlays", mock(OverlayManager.class));
		set("mouse", mock(MouseManager.class));
		set("http", new OkHttpClient());
		set("gson", new Gson());
		set("config", config);
		plugin.startUp();
		// Let it connect to nothing, so that the tests can give it a relay.
		Thread.sleep(200);
	}

	@After
	public void stop()
	{
		plugin.shutDown();
	}

	private void changed(String key)
	{
		ConfigChanged event = new ConfigChanged();
		event.setGroup(FriendCamConfig.GROUP);
		event.setKey(key);
		plugin.onConfigChanged(event);
	}

	@Test
	public void aNewGroupDoesNotInheritSharing()
	{
		when(config.share()).thenReturn(true);
		when(config.shareStats()).thenReturn(true);
		when(config.shareInventory()).thenReturn(true);
		when(config.shareEquipment()).thenReturn(true);
		changed(FriendCamConfig.RELAY);
		verify(config, never()).setShare(anyBoolean());
		changed(FriendCamConfig.CODE);
		verify(config).setShare(false);
		verify(config).setShareStats(false);
		verify(config).setShareInventory(false);
		verify(config).setShareEquipment(false);
	}

	@Test
	public void nothingIsSharedWithoutTheCamera()
	{
		when(config.shareInventory()).thenReturn(true);
		changed(FriendCamConfig.SHARE);
		verify(config).setShareInventory(false);
	}

	@Test
	public void thePanelOnlyOffersTheRestWithTheCamera() throws Exception
	{
		when(config.joinCode()).thenReturn(GroupKey.create());
		when(config.shareStats()).thenReturn(true);
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			FriendCamPanel panel = new FriendCamPanel(plugin, config);
			panel.update(new FriendCamPlugin.View());
			assertEquals("Camera on off, Stats off off, Inventory off off, Equipment off off", boxes(panel));
			when(config.share()).thenReturn(true);
			panel.update(new FriendCamPlugin.View());
			assertEquals("Camera on on, Stats on on, Inventory on off, Equipment on off", boxes(panel));
		});
	}

	/** Each box: whether it can be used, and whether it is ticked. */
	private static String boxes(java.awt.Container in)
	{
		StringBuilder all = new StringBuilder();
		for (java.awt.Component c : in.getComponents())
		{
			String text = "";
			if (c instanceof javax.swing.JCheckBox)
			{
				javax.swing.JCheckBox box = (javax.swing.JCheckBox) c;
				text = box.getText() + (box.isEnabled() ? " on" : " off") + (box.isSelected() ? " on" : " off");
			}
			else if (c instanceof java.awt.Container)
			{
				text = boxes((java.awt.Container) c);
			}
			if (!text.isEmpty())
			{
				all.append(all.length() > 0 ? ", " : "").append(text);
			}
		}
		return all.toString();
	}

	@Test
	public void aFailingRelayGetsARest() throws Exception
	{
		Set<String> takes = ConcurrentHashMap.newKeySet();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange ->
		{
			if (exchange.getRequestMethod().equals("PUT"))
			{
				takes.add(exchange.getRequestURI().getPath().replaceAll("/[^/]*$", ""));
			}
			exchange.getRequestBody().readAllBytes();
			exchange.sendResponseHeaders(500, -1);
			exchange.close();
		});
		server.start();
		try
		{
			Player me = mock(Player.class);
			when(me.getWorldLocation()).thenReturn(new WorldPoint(3200, 3200, 0));
			WorldView view = mock(WorldView.class);
			IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
			when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
			doReturn(empty).when(view).npcs();
			doReturn(empty).when(view).players();
			when(client.getTopLevelWorldView()).thenReturn(view);
			when(client.getLocalPlayer()).thenReturn(me);
			when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
			when(client.getWorldType()).thenReturn(EnumSet.noneOf(WorldType.class));
			when(config.share()).thenReturn(true);
			plugin.rest = 2_000_000_000L;
			plugin.minDelay = 0;
			set("relay", new Relay(new OkHttpClient(), new Gson(), "http://127.0.0.1:" + server.getAddress().getPort(),
				new GroupKey(GroupKey.create()), GroupKey.token()));
			set("watched", true);
			long began = System.nanoTime();
			while (System.nanoTime() - began < 2_500_000_000L)
			{
				plugin.onGameTick(new GameTick());
				Thread.sleep(50);
			}
			assertEquals("one take, then a rest", 1, takes.size());
			while (System.nanoTime() - began < 10_000_000_000L && takes.size() < 2)
			{
				plugin.onGameTick(new GameTick());
				Thread.sleep(50);
			}
			assertEquals("then it tries again", 2, takes.size());
		}
		finally
		{
			server.stop(0);
		}
	}

	/** The names on the open cameras, in order. */
	private String cameras() throws Exception
	{
		StringBuilder all = new StringBuilder();
		for (Object each : (List<?>) get(plugin, "open"))
		{
			all.append(((Watcher) get(each, "watcher")).name).append(' ');
		}
		return all.toString().trim();
	}

	private static Object get(Object from, String field) throws Exception
	{
		java.lang.reflect.Field f = from.getClass().getDeclaredField(field);
		f.setAccessible(true);
		return f.get(from);
	}

	private static Relay.Member friend(int number)
	{
		Relay.Member member = new Relay.Member();
		member.id = "id" + number;
		member.card = new Relay.Card();
		member.card.name = "F" + number;
		member.card.sharing = true;
		member.takes = List.of();
		return member;
	}

	/** A plugin in a group whose relay does not answer, with everything on the client thread done at once. */
	private void inAGroup() throws Exception
	{
		ClientThread now = mock(ClientThread.class);
		doAnswer(call ->
		{
			((Runnable) call.getArgument(0)).run();
			return null;
		}).when(now).invoke(any(Runnable.class));
		doAnswer(call ->
		{
			((Runnable) call.getArgument(0)).run();
			return null;
		}).when(now).invokeLater(any(Runnable.class));
		set("clientThread", now);
		set("overlays", mock(OverlayManager.class));
		set("mouse", mock(MouseManager.class));
		set("room", mock(Room.class, RETURNS_DEEP_STUBS));
		set("relay", new Relay(new OkHttpClient(), new Gson(), "http://127.0.0.1:1", new GroupKey(GroupKey.create()),
			GroupKey.token()));
	}

	@Test
	public void inTheGameThereIsOneCamera() throws Exception
	{
		inAGroup();
		plugin.watch(friend(1));
		plugin.watch(friend(2));
		assertEquals("F2", cameras());
	}

	@Test
	public void theWindowTakesSixAndClosesThemOneByOne() throws Exception
	{
		inAGroup();
		when(config.popOut()).thenReturn(true);
		for (int i = 1; i <= 8; i++)
		{
			plugin.watch(friend(i));
		}
		plugin.watch(friend(3));
		assertEquals("F1 F2 F3 F4 F5 F6", cameras());
		plugin.stopWatching("id2");
		plugin.watch(friend(7));
		assertEquals("F1 F3 F4 F5 F6 F7", cameras());
	}

	@Test
	public void theOthersStayWhenOneBreaks() throws Exception
	{
		inAGroup();
		when(config.popOut()).thenReturn(true);
		for (int i = 1; i <= 3; i++)
		{
			plugin.watch(friend(i));
		}
		Object broken = ((List<?>) get(plugin, "open")).get(1);
		((LiveViewer) get(broken, "viewer")).chunk(1,
			List.of(new Gson().fromJson("{'type':'friendcam.header','format':'other'}", JsonObject.class)), false);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		// More than one round: a slow first tick may leave some for the next.
		for (int i = 0; i < 5; i++)
		{
			plugin.onClientTick(new ClientTick());
		}
		assertEquals("F1 F3", cameras());
	}

	@Test
	public void eachCameraFollowsItsOwnFriendBack() throws Exception
	{
		inAGroup();
		when(config.popOut()).thenReturn(true);
		plugin.watch(friend(1));
		plugin.watch(friend(2));
		Relay.Member back = friend(2);
		back.id = "new";
		java.lang.reflect.Method follow = null;
		for (java.lang.reflect.Method m : FriendCamPlugin.class.getDeclaredMethods())
		{
			if (m.getName().equals("follow"))
			{
				follow = m;
			}
		}
		follow.setAccessible(true);
		for (Object each : (List<?>) get(plugin, "open"))
		{
			follow.invoke(plugin, each, List.of(friend(1), back), get(plugin, "relay"));
		}
		assertEquals("F1 F2", cameras());
		plugin.stopWatching("new");
		assertEquals("F1", cameras());
	}

	private static void call(Object on, String method) throws Exception
	{
		java.lang.reflect.Method m = on.getClass().getDeclaredMethod(method);
		m.setAccessible(true);
		m.invoke(on);
	}

	/** One watcher, whose name the test picks. Status 0 hangs up. */
	@Test
	public void nobodyWatchesUnseen() throws Exception
	{
		// Switches, as stubbing again would race with the panel, which reads the settings on its own thread.
		boolean[] share = {true};
		GameState[] state = {GameState.LOADING};
		when(config.share()).thenAnswer(call -> share[0]);
		when(client.getGameState()).thenAnswer(call -> state[0]);
		// No beats but the ones asked for here.
		((java.util.concurrent.ExecutorService) get(plugin, "net")).shutdownNow();
		set("net", java.util.concurrent.Executors.newSingleThreadScheduledExecutor());
		inAGroup();
		GroupKey group = new GroupKey(GroupKey.create());
		String[] name = {"<img=1>"};
		int[] status = {200};
		List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
		Relay[] relay = new Relay[1];
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange ->
		{
			asked.add(exchange.getRequestMethod());
			exchange.getRequestBody().readAllBytes();
			byte[] answer;
			try
			{
				StringBuilder members = new StringBuilder();
				for (String id : new String[]{relay[0].me, "w"})
				{
					String card = "{\"name\":\"" + (id.equals("w") ? name[0] : "Me")
						+ "\",\"sharing\":true,\"note\":\"\"}";
					members.append(members.length() > 0 ? "," : "").append("{\"id\":\"").append(id)
						.append("\",\"takes\":[],\"watchers\":[")
						.append(id.equals("w") ? "" : "\"w\"").append("],\"blob\":\"")
						.append(java.util.Base64.getEncoder()
							.encodeToString(group.seal(card.getBytes("UTF-8"), "card " + id)))
						.append("\"}");
				}
				answer = ("{\"members\":[" + members + "]}").getBytes("UTF-8");
			}
			catch (java.security.GeneralSecurityException e)
			{
				throw new java.io.IOException(e);
			}
			exchange.sendResponseHeaders(status[0], answer.length);
			exchange.getResponseBody().write(answer);
			exchange.close();
		});
		server.start();
		try
		{
			relay[0] = new Relay(new OkHttpClient(), new Gson(), "http://127.0.0.1:" + server.getAddress().getPort(),
				group, GroupKey.token());
			set("name", "Me");
			set("relay", relay[0]);
			when(config.popup()).thenReturn(true);
			call(plugin, "beat");
			assertEquals("a watcher without a proper name gets no picture", false, get(plugin, "watched"));
			assertEquals("", WatchedSign.text(plugin.filmedFor()));

			name[0] = "Bob";
			call(plugin, "beat");
			assertEquals(true, get(plugin, "watched"));
			assertEquals("Bob's camera is news", List.of("Bob"), ((LivePopup) get(plugin, "popup")).names());
			verify(client, never()).addChatMessage(any(), any(), any(), any());
			state[0] = GameState.LOGGED_IN;
			call(plugin, "beat");
			call(plugin, "beat");
			verify(client, times(1)).addChatMessage(any(), any(), eq("Bob is watching your camera."), any());

			status[0] = 500;
			call(plugin, "beat");
			assertEquals("one failure is not the end", true, get(plugin, "watched"));
			assertEquals("still filmed, so still said", "Bob is watching you", WatchedSign.text(plugin.filmedFor()));
			set("note", "on a PvP world");
			assertEquals("paused", "", WatchedSign.text(plugin.filmedFor()));
			set("note", "");
			set("answered", System.nanoTime() - 16_000_000_000L);
			call(plugin, "beat");
			assertEquals(false, get(plugin, "watched"));
			assertEquals("", WatchedSign.text(plugin.filmedFor()));

			status[0] = 200;
			share[0] = false;
			asked.clear();
			assertEquals("gone at once", List.of(), plugin.filmedFor());
			changed(FriendCamConfig.SHARE);
			for (int i = 0; i < 50 && asked.size() < 2; i++)
			{
				Thread.sleep(50);
			}
			assertEquals("what was filmed is taken back", List.of("DELETE", "POST"), asked);
			call(plugin, "beat");
			share[0] = true;
			call(plugin, "beat");
			verify(client, times(2)).addChatMessage(any(), any(), eq("Bob is watching your camera."), any());
		}
		finally
		{
			server.stop(0);
		}
	}

	@Test
	public void nothingLeavesBeforeItIsOldEnough() throws Exception
	{
		assertEquals("seconds", 6, FriendCamPlugin.MIN_DELAY_NANOS / 1e9, 0);
		assertEquals("seconds", 15, FriendCamPlugin.WILDERNESS_DELAY_NANOS / 1e9, 0);
		assertEquals(FriendCamPlugin.MIN_DELAY_NANOS, plugin.minDelay);
		assertEquals(FriendCamPlugin.WILDERNESS_DELAY_NANOS, plugin.wildernessDelay);
		List<String> order = new java.util.concurrent.CopyOnWriteArrayList<>();
		java.util.Map<String, Long> arrived = new ConcurrentHashMap<>(), filmed = new java.util.HashMap<>();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange ->
		{
			String number = exchange.getRequestURI().getPath().replaceAll(".*/", "");
			arrived.put(number, System.nanoTime());
			order.add(number);
			exchange.getRequestBody().readAllBytes();
			exchange.sendResponseHeaders(204, -1);
			exchange.close();
		});
		server.start();
		try
		{
			inAGroup();
			when(config.share()).thenReturn(true);
			set("relay", new Relay(new OkHttpClient(), new Gson(),
				"http://127.0.0.1:" + server.getAddress().getPort(), new GroupKey(GroupKey.create()), GroupKey.token()));
			plugin.minDelay = 400_000_000L;
			plugin.wildernessDelay = 1_200_000_000L;
			java.lang.reflect.Method send = FriendCamPlugin.class.getDeclaredMethod("send",
				friendcam.capture.ChunkWriter.class, long.class, int.class, List.class, boolean.class);
			send.setAccessible(true);
			// Outside, inside, one that began inside and ended outside, and two more outside.
			boolean[] had = {false, true, true, false, false}, in = {false, true, false, false, false};
			for (int i = 0; i < 5; i++)
			{
				set("wilderness", had[i]);
				set("inWilderness", in[i]);
				filmed.put("" + i, System.nanoTime());
				send.invoke(plugin, new friendcam.capture.ChunkWriter(new Gson()), 1000L, i, List.of(), i == 4);
				assertEquals("the next chunk starts where the player is now", in[i], get(plugin, "wilderness"));
				Thread.sleep(30);
			}
			for (int i = 0; i < 100 && order.size() < 5; i++)
			{
				Thread.sleep(50);
			}
			assertEquals(List.of("0", "1", "2", "3", "4"), order);
			for (int i = 0; i < 5; i++)
			{
				long age = arrived.get("" + i) - filmed.get("" + i);
				assertTrue(i + " was " + age, age >= (had[i] ? plugin.wildernessDelay : plugin.minDelay));
			}
			assertTrue("outside is not held as long", arrived.get("0") - filmed.get("0") < plugin.wildernessDelay);
		}
		finally
		{
			server.stop(0);
		}
	}

	@Test
	public void theGameSaysWhenItIsTheWilderness() throws Exception
	{
		inAGroup();
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getWorldType()).thenReturn(EnumSet.noneOf(WorldType.class));
		when(client.getVarbitValue(net.runelite.api.gameval.VarbitID.INSIDE_WILDERNESS)).thenReturn(1);
		plugin.onGameTick(new GameTick());
		assertEquals(true, get(plugin, "wilderness"));
		when(client.getVarbitValue(net.runelite.api.gameval.VarbitID.INSIDE_WILDERNESS)).thenReturn(0);
		plugin.onGameTick(new GameTick());
		assertEquals("nothing is being filmed, so nothing is left to hold", false, get(plugin, "wilderness"));
	}
}
