package friendcam;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.inject.Provides;
import friendcam.capture.Camera;
import friendcam.capture.ChunkWriter;
import friendcam.viewer.LiveViewer;
import friendcam.viewer.Picture;
import friendcam.viewer.Room;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WorldType;
import net.runelite.api.events.*;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.input.MouseManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@PluginDescriptor(
	name = "Friend Cam",
	description = "Watch your friends play in a small window, a few seconds late. Based on Zoinkwiz's 3D Replay Recorder.",
	tags = {"cctv", "friends", "camera", "group", "spectate", "live"})
public class FriendCamPlugin extends Plugin
{
	private static final Logger log = LoggerFactory.getLogger(FriendCamPlugin.class);
	private static final Set<WorldType> PVP = EnumSet.of(WorldType.PVP, WorldType.HIGH_RISK, WorldType.DEADMAN,
		WorldType.BOUNTY,
		WorldType.PVP_ARENA, WorldType.LAST_MAN_STANDING);
	private static final long BEAT_S = 4, POLL_MS = 500;
	/** Game ticks of film waiting for a slow upload, about half a minute on top of the enforced delay. */
	private static final int MAX_WAITING = 75;
	/**
	 * How old everything is, at the least, before it leaves this client, so that it is of little use for reacting to the
	 * game or for scouting. Deliberately not a setting.
	 */
	static final long MIN_DELAY_NANOS = 6_000_000_000L, WILDERNESS_DELAY_NANOS = 15_000_000_000L;
	/** Keeps filming through a lost beat, for as long as the relay remembers who watches. */
	private static final long LOST_NANOS = 15_000_000_000L;

	/** What the side panel shows. */
	static final class View
	{
		String status = "";
		boolean joined;
		List<Relay.Member> members = List.of();
		/** The IDs of those whose cameras are open. */
		Set<String> watching = Set.of();
		List<String> watchedBy = List.of();
	}

	/** One open camera, and what fetches it. */
	private static final class Watching
	{
		LiveViewer viewer;
		volatile Watcher watcher;
		ScheduledFuture<?> polling;
	}

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private ClientToolbar toolbar;
	@Inject
	private OverlayManager overlays;
	@Inject
	private MouseManager mouse;
	@Inject
	private OkHttpClient http;
	@Inject
	private Gson gson;
	@Inject
	private FriendCamConfig config;

	private final String token = GroupKey.token();
	private ScheduledExecutorService net;
	private ScheduledExecutorService downloads;
	private ScheduledExecutorService uploads;
	/** In the order they were filmed. Every upload task takes the first. */
	private Queue<Runnable> held;
	private volatile boolean enabled;
	private volatile Relay relay;
	/** The open cameras. Changed on the client thread only. */
	private final List<Watching> open = new CopyOnWriteArrayList<>();
	private int turn;
	private static final long TICK_NANOS = 3_000_000L;
	private volatile boolean watched;
	/** Someone watching can't fill in the scenery. */
	private volatile boolean whole;
	private volatile Picture picture;
	private final AtomicBoolean asking = new AtomicBoolean();
	/** When the last extra beat was done. One serves all cameras. */
	private volatile long asked = System.nanoTime();
	/** An upload failed part way through this take, so the rest of it is useless. */
	private volatile long brokenTake;
	private final AtomicInteger waiting = new AtomicInteger();
	private static final Set<String> EXTRAS = Set.of(FriendCamConfig.SHARE_STATS, FriendCamConfig.SHARE_INVENTORY,
		FriendCamConfig.SHARE_EQUIPMENT);
	private volatile String name, note = "";
	private volatile View view = new View();
	private final WatchedSign sign = new WatchedSign(this::filmedFor);
	private final LivePopup popup = new LivePopup(this::watch, System::nanoTime);
	/** The watchers the player has seen a chat message about. */
	private final Set<String> told = ConcurrentHashMap.newKeySet();
	/** When the relay last answered a beat. On the net thread. */
	private long answered;
	// Client thread.
	private Camera camera;
	private Room room;
	private long filming, restingSince;
	private boolean resting;
	/** Nanoseconds. Tests shorten it. */
	long rest = 5_000_000_000L;
	long minDelay = MIN_DELAY_NANOS, wildernessDelay = WILDERNESS_DELAY_NANOS;
	/** Some of what was filmed since the last chunk was in the Wilderness. */
	private boolean wilderness, inWilderness;
	private long lastRelease = System.nanoTime();
	// Swing thread.
	private FriendCamPanel panel;
	private NavigationButton button;

	@Provides
	FriendCamConfig config(ConfigManager manager)
	{
		return manager.getConfig(FriendCamConfig.class);
	}

	@Override
	protected void startUp()
	{
		enabled = true;
		if (!config.share())
		{
			cameraOnly();
		}
		overlays.add(sign);
		overlays.add(popup);
		mouse.registerMouseListener(popup);
		picture = picture();
		room = new Room(frame(), this::others);
		camera = new Camera(client, gson, this::send, System::nanoTime);
		net = Executors.newSingleThreadScheduledExecutor(task -> thread(task, "Friend Cam"));
		downloads = Executors.newScheduledThreadPool(Room.MOST, task -> thread(task, "Friend Cam in"));
		held = new ConcurrentLinkedQueue<>();
		waiting.set(0);
		uploads = Executors.newSingleThreadScheduledExecutor(task -> thread(task, "Friend Cam out"));
		net.execute(this::connect);
		net.scheduleWithFixedDelay(this::beat, 1, BEAT_S, TimeUnit.SECONDS);
		SwingUtilities.invokeLater(() ->
		{
			if (!enabled)
			{
				return;
			}
			panel = new FriendCamPanel(this, config);
			button = NavigationButton.builder().tooltip("Friend Cam").icon(icon()).priority(8).panel(panel).build();
			toolbar.addNavigation(button);
			panel.update(view);
		});
	}

	@Override
	protected void shutDown()
	{
		enabled = false;
		overlays.remove(sign);
		overlays.remove(popup);
		mouse.unregisterMouseListener(popup);
		// By the time this runs, the plugin may have been started again.
		Camera last = camera;
		Room closing = room;
		clientThread.invoke(() ->
		{
			last.stop("plugin stopped");
			closeAll();
			closing.close();
		});
		Relay leaving = relay;
		relay = null;
		watched = false;
		if (leaving != null)
		{
			net.execute(() -> leave(leaving));
		}
		net.shutdown();
		downloads.shutdown();
		uploads.shutdownNow();
		SwingUtilities.invokeLater(() ->
		{
			if (button != null)
			{
				toolbar.removeNavigation(button);
			}
			button = null;
			panel = null;
		});
	}

	private static Thread thread(Runnable task, String name)
	{
		Thread thread = new Thread(task, name);
		thread.setDaemon(true);
		return thread;
	}

	private Picture picture()
	{
		return new Picture(config.resolution(), config.distance(), config.fps()).sky(config.sky(), config.view())
			.combat(config.combat()).overlaySize(config.overlaySize())
			.stats(config.statsCorner(), config.hitpoints(), config.prayer(), config.run(), config.special())
			.items(config.inventory() ? config.inventoryCorner() : null,
				config.equipment() ? config.equipmentCorner() : null);
	}

	private static BufferedImage icon()
	{
		BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.setColor(new Color(200, 205, 214));
		g.fillRoundRect(0, 4, 11, 9, 3, 3);
		g.fillPolygon(new int[]{11, 16, 16, 11}, new int[]{8, 4, 13, 10}, 4);
		g.setColor(new Color(226, 72, 72));
		g.fillOval(2, 6, 3, 3);
		g.dispose();
		return image;
	}

	// The group

	/** On the net thread. */
	private void connect()
	{
		Relay old = relay;
		relay = null;
		watched = false;
		popup.reset();
		clientThread.invoke(this::closeAll);
		if (old != null)
		{
			leave(old);
		}
		if (!enabled)
		{
			return;
		}
		if (!GroupKey.valid(config.joinCode()))
		{
			publish(config.joinCode().isEmpty() ? "Create a group, or enter a friend's invite."
				: "That join code is not complete.", List.of(), List.of());
			return;
		}
		if (config.relay().trim().isEmpty())
		{
			publish("Set the relay address in the plugin's settings.", List.of(), List.of());
			return;
		}
		try
		{
			Relay next = new Relay(http, gson, config.relay(), new GroupKey(config.joinCode()), token);
			// The members shown so far belong to the old group.
			publish("Connecting...", List.of(), List.of());
			relay = next;
			beat();
		}
		catch (IllegalArgumentException e)
		{
			publish(e.getMessage(), List.of(), List.of());
		}
	}

	private void leave(Relay old)
	{
		try
		{
			old.leave();
		}
		catch (IOException e)
		{
			log.debug("Could not leave the group; the relay will forget us", e);
		}
	}

	private void beat()
	{
		Relay now = relay;
		if (now == null)
		{
			return;
		}
		String me = name;
		if (me == null)
		{
			publish("Log in to the game to join your group.", List.of(), List.of());
			return;
		}
		try
		{
			Relay.Card card = new Relay.Card();
			card.name = me;
			card.sharing = config.share();
			card.note = note;
			card.whole = open.stream().anyMatch(each -> each.viewer.whole());
			List<Relay.Member> all = now.beat(card, watching());
			answered = System.nanoTime();
			List<Relay.Member> others = new ArrayList<>();
			List<String> watchers = new ArrayList<>();
			for (Relay.Member member : all)
			{
				if (member.id.equals(now.me))
				{
					watchers = member.watchers;
				}
				else
				{
					others.add(member);
				}
			}
			for (Watching each : open)
			{
				follow(each, others, now);
			}
			popup.update(others, watching(), config.popup());
			boolean share = config.share(), scenery = false;
			told.retainAll(share ? watchers : List.of());
			List<String> names = new ArrayList<>();
			for (Relay.Member member : others)
			{
				if (!watchers.contains(member.id))
				{
					continue;
				}
				names.add(member.card.name);
				scenery |= member.card.whole;
				if (share && !told.contains(member.id))
				{
					tell(member);
				}
			}
			whole = scenery;
			// Only for those the player can see: a client that hides its name gets no picture.
			watched = config.share() && now == relay && !names.isEmpty();
			publish("", others, share ? names : List.of());
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("Friend Cam relay", e);
			if (System.nanoTime() - answered > LOST_NANOS)
			{
				watched = false;
			}
			for (Watching each : open)
			{
				each.watcher.screen.trouble("Can't reach the relay, retrying...");
			}
			publish("Can't use the relay: " + e.getMessage(), view.members,
				watched ? view.watchedBy : List.of());
		}
	}

	/** Who sees the player right now. */
	List<String> filmedFor()
	{
		return enabled && watched && config.share() && note.isEmpty() ? view.watchedBy : List.of();
	}

	private Set<String> watching()
	{
		Set<String> ids = new HashSet<>();
		for (Watching each : open)
		{
			ids.add(each.watcher.member);
		}
		return ids;
	}

	/** Tells an open camera what the group says about its friend. On the net thread. */
	private void follow(Watching each, List<Relay.Member> others, Relay from)
	{
		Watcher now = each.watcher;
		Relay.Member friend = Watcher.find(others, now.member, now.name);
		if (friend != null && !friend.id.equals(now.member))
		{
			now = new Watcher(friend.id, now.name, from::get, now.screen, System::currentTimeMillis);
			each.watcher = now;
		}
		if (friend != null)
		{
			now.known(friend.takes);
		}
		now.screen.trouble(Watcher.trouble(now.name, friend));
	}

	private void publish(String status, List<Relay.Member> members, List<String> watchedBy)
	{
		View next = new View();
		next.status = status;
		next.joined = relay != null;
		next.members = members;
		next.watchedBy = watchedBy;
		next.watching = watching();
		view = next;
		SwingUtilities.invokeLater(() ->
		{
			if (panel != null)
			{
				panel.update(next);
			}
		});
	}

	private void say(String text)
	{
		clientThread.invokeLater(() ->
		{
			if (enabled && client.getGameState() == GameState.LOGGED_IN)
			{
				client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", text, null);
			}
		});
	}

	/** Says who is watching. Tried again at the next beat if the game can't show it now. */
	private void tell(Relay.Member watcher)
	{
		clientThread.invokeLater(() ->
		{
			if (enabled && client.getGameState() == GameState.LOGGED_IN && told.add(watcher.id))
			{
				client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", watcher.card.name + " is watching your camera.",
					null);
			}
		});
	}

	/** Stats, inventory and equipment are never shared without the camera. */
	private void cameraOnly()
	{
		if (config.shareStats())
		{
			config.setShareStats(false);
		}
		if (config.shareInventory())
		{
			config.setShareInventory(false);
		}
		if (config.shareEquipment())
		{
			config.setShareEquipment(false);
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!FriendCamConfig.GROUP.equals(event.getGroup()) || !enabled)
		{
			return;
		}
		if (FriendCamConfig.SHARE.equals(event.getKey()))
		{
			if (!config.share())
			{
				watched = false;
				cameraOnly();
				// Leaving takes what was filmed off the relay. The beat joins again.
				net.execute(() ->
				{
					if (relay != null)
					{
						leave(relay);
					}
				});
			}
			net.execute(this::beat);
			SwingUtilities.invokeLater(() ->
			{
				if (panel != null)
				{
					panel.update(view);
				}
			});
		}
		else if (FriendCamConfig.CODE.equals(event.getKey()) || FriendCamConfig.RELAY.equals(event.getKey()))
		{
			// Sharing was agreed to for the old group only.
			if (FriendCamConfig.CODE.equals(event.getKey()))
			{
				if (config.share())
				{
					config.setShare(false);
				}
				cameraOnly();
			}
			net.execute(this::connect);
		}
		else if (EXTRAS.contains(event.getKey()) || FriendCamConfig.POP_OUT.equals(event.getKey()))
		{
			SwingUtilities.invokeLater(() ->
			{
				if (panel != null)
				{
					panel.update(view);
				}
			});
		}
		else
		{
			picture = picture();
		}
	}

	// Watching

	/** Whether Watch adds a camera or replaces the open one. */
	boolean together()
	{
		return config.popOut() || open.size() > 1;
	}

	/** Friends who share and aren't on screen, for the window's own menu. */
	private Map<String, Runnable> others()
	{
		Map<String, Runnable> all = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		Set<String> shown = watching();
		for (Relay.Member member : view.members)
		{
			if (member.card.sharing && !shown.contains(member.id))
			{
				all.put(member.card.name, () -> watch(member));
			}
		}
		return all;
	}

	/** From the side panel, or the window's menu. */
	void watch(Relay.Member member)
	{
		clientThread.invoke(() ->
		{
			Relay from = relay;
			if (!enabled || from == null || watching().contains(member.id))
			{
				return;
			}
			if (together())
			{
				if (open.size() >= Room.MOST)
				{
					return;
				}
				if (!config.popOut())
				{
					config.setPopOut(true);
				}
				for (Watching each : open)
				{
					each.viewer.popOut();
				}
			}
			else
			{
				closeAll();
			}
			Watching next = new Watching();
			LiveViewer screen = new LiveViewer(client, overlays, mouse, member.card.name, frame(), room, () -> picture,
				() -> clientThread.invokeLater(() -> stopWatching(next)), System::nanoTime);
			next.viewer = screen;
			next.watcher = new Watcher(member.id, member.card.name, from::get, new Watcher.Screen()
			{
				@Override
				public void chunk(long take, Relay.Chunk chunk)
				{
					clientThread.invoke(() -> screen.chunk(take, chunk.rows, chunk.last));
				}

				@Override
				public void skipTo(long take)
				{
					clientThread.invoke(() -> screen.skipTo(take));
				}

				@Override
				public void trouble(String why)
				{
					clientThread.invoke(() -> screen.trouble(why));
				}
			}, System::currentTimeMillis);
			next.watcher.known(member.takes);
			open.add(next);
			next.polling = downloads.scheduleWithFixedDelay(() -> poll(next), 0, POLL_MS, TimeUnit.MILLISECONDS);
			// Tell the friend's client at once rather than at the next beat.
			net.execute(this::beat);
		});
	}

	/** Where the camera's own window was, and whether it is used. */
	private LiveViewer.Frame frame()
	{
		return new LiveViewer.Frame()
		{
			@Override
			public boolean out()
			{
				return config.popOut();
			}

			@Override
			public void out(boolean out)
			{
				config.setPopOut(out);
			}

			@Override
			public Rectangle bounds()
			{
				return config.popOutBounds();
			}

			@Override
			public void bounds(Rectangle bounds)
			{
				config.setPopOutBounds(bounds);
			}

			@Override
			public Image icon()
			{
				return FriendCamPlugin.icon();
			}

			@Override
			public Rectangle window()
			{
				return config.window();
			}

			@Override
			public void window(Rectangle window)
			{
				config.setWindow(window);
			}

			@Override
			public String view()
			{
				return config.cameraView();
			}

			@Override
			public void view(String view)
			{
				config.setCameraView(view);
			}
		};
	}

	/** From the side panel. */
	void stopWatching(String member)
	{
		clientThread.invoke(() ->
		{
			for (Watching each : open)
			{
				if (each.watcher.member.equals(member))
				{
					stopWatching(each);
				}
			}
		});
	}

	private void stopWatching(Watching which)
	{
		close(which);
		if (enabled)
		{
			net.execute(this::beat);
		}
	}

	private void close(Watching which)
	{
		if (!open.remove(which))
		{
			return;
		}
		which.polling.cancel(false);
		which.viewer.close();
	}

	private void closeAll()
	{
		for (Watching each : open)
		{
			close(each);
		}
	}

	private void poll(Watching each)
	{
		Watcher now = each.watcher;
		try
		{
			now.poll();
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("Friend Cam download", e);
		}
		// New takes are announced in the answer to a beat, and the ordinary beat is too slow for a five second delay.
		if (now.expecting() && enabled && System.nanoTime() - asked > POLL_MS * 800_000
			&& asking.compareAndSet(false, true))
		{
			try
			{
				net.execute(() ->
				{
					beat();
					asked = System.nanoTime();
					asking.set(false);
				});
			}
			catch (RejectedExecutionException stopped)
			{
				log.debug("Friend Cam is stopping");
			}
		}
	}

	// Being watched

	private void send(ChunkWriter writer, long take, int number, List<JsonObject> rows, boolean last)
	{
		filming = take;
		Relay to = relay;
		if (to == null)
		{
			return;
		}
		if (waiting.get() * config.updateTicks() >= MAX_WAITING)
		{
			brokenTake = take;
		}
		if (brokenTake == take)
		{
			return;
		}
		// A chunk filmed after leaving the Wilderness still has to wait for those before it.
		long now = System.nanoTime();
		lastRelease = Math.max(lastRelease, now + (wilderness ? wildernessDelay : minDelay));
		wilderness = inWilderness;
		waiting.incrementAndGet();
		Queue<Runnable> queue = held;
		queue.add(() -> upload(to, writer, take, number, rows, last));
		try
		{
			uploads.schedule(() -> queue.remove().run(), lastRelease - now, TimeUnit.NANOSECONDS);
		}
		catch (RejectedExecutionException stopped)
		{
			waiting.decrementAndGet();
		}
	}

	private void upload(Relay to, ChunkWriter writer, long take, int number, List<JsonObject> rows, boolean last)
	{
		try
		{
			if (brokenTake == take || to != relay)
			{
				return;
			}
			if (!config.share())
			{
				brokenTake = take;
				return;
			}
			byte[] packed = writer.pack(rows);
			try
			{
				to.put(take, number, packed, last);
			}
			catch (IOException first)
			{
				to.put(take, number, packed, last);
			}
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("Friend Cam upload", e);
			brokenTake = take;
		}
		finally
		{
			waiting.decrementAndGet();
		}
	}

	/** Friends hear of a change at once, not at the next beat. */
	private void note(String why)
	{
		if (why.equals(note))
		{
			return;
		}
		note = why;
		if (enabled)
		{
			net.execute(this::beat);
		}
	}

	private String pause()
	{
		for (WorldType type : client.getWorldType())
		{
			if (PVP.contains(type))
			{
				return "on a PvP world";
			}
		}
		return "";
	}

	// The game

	@Subscribe
	public void onGameTick(GameTick event)
	{
		Player me = client.getLocalPlayer();
		if (me != null && me.getName() != null)
		{
			name = me.getName();
		}
		note(pause());
		if (camera.rolling() && brokenTake == filming && filming != 0)
		{
			// Every take opens with the whole scene, so give a failing relay some rest before the next.
			camera.stop("upload failed");
			filming = 0;
			resting = true;
			restingSince = System.nanoTime();
		}
		if (resting && System.nanoTime() - restingSince >= rest)
		{
			resting = false;
		}
		camera.sharing(config.shareStats(), config.shareInventory(), config.shareEquipment());
		camera.every(config.updateTicks());
		camera.whole(whole);
		inWilderness = client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) == 1;
		wilderness = inWilderness || wilderness && camera.rolling();
		camera.gameTick(watched && note.isEmpty() && !resting);
	}

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		camera.clientTick();
		// All cameras share one time budget. The next tick continues where this one ran out.
		long began = System.nanoTime();
		List<Watching> now = new ArrayList<>(open);
		for (int i = 0; i < now.size() && System.nanoTime() - began < TICK_NANOS; i++)
		{
			Watching each = now.get(Math.floorMod(turn++, now.size()));
			try
			{
				each.viewer.tick();
			}
			catch (IOException | RuntimeException e)
			{
				log.warn("Friend Cam picture stopped", e);
				stopWatching(each);
				say("Friend Cam: " + each.watcher.name + "'s picture stopped. "
					+ (e instanceof IOException ? e.getMessage() : "Open the camera again to retry."));
			}
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		switch (event.getGameState())
		{
			case LOADING:
			case LOGGED_IN:
				camera.loading();
				break;
			case HOPPING:
			case CONNECTION_LOST:
			case LOGIN_SCREEN:
				camera.stop("left the world");
				if (event.getGameState() == GameState.LOGIN_SCREEN)
				{
					note(Relay.Card.LOGGED_OUT);
				}
				break;
			default:
				break;
		}
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned e)
	{
		camera.any(c -> c.actorSpawned(e.getNpc()));
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned e)
	{
		camera.any(c -> c.actorDespawned(e.getNpc()));
	}

	@Subscribe
	public void onPlayerSpawned(PlayerSpawned e)
	{
		camera.any(c -> c.actorSpawned(e.getPlayer()));
	}

	@Subscribe
	public void onPlayerDespawned(PlayerDespawned e)
	{
		camera.any(c -> c.actorDespawned(e.getPlayer()));
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied e)
	{
		camera.inScene(c -> c.hitsplat(e.getActor(), e.getHitsplat(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onProjectileMoved(ProjectileMoved e)
	{
		camera.inScene(c -> c.projectile(e.getProjectile(), client.getLocalPlayer()));
	}

	@Subscribe
	public void onGameObjectSpawned(GameObjectSpawned e)
	{
		object(e.getTile(), e.getGameObject(), true);
	}

	@Subscribe
	public void onGameObjectDespawned(GameObjectDespawned e)
	{
		object(e.getTile(), e.getGameObject(), false);
	}

	@Subscribe
	public void onWallObjectSpawned(WallObjectSpawned e)
	{
		object(e.getTile(), e.getWallObject(), true);
	}

	@Subscribe
	public void onWallObjectDespawned(WallObjectDespawned e)
	{
		object(e.getTile(), e.getWallObject(), false);
	}

	@Subscribe
	public void onGroundObjectSpawned(GroundObjectSpawned e)
	{
		object(e.getTile(), e.getGroundObject(), true);
	}

	@Subscribe
	public void onGroundObjectDespawned(GroundObjectDespawned e)
	{
		object(e.getTile(), e.getGroundObject(), false);
	}

	@Subscribe
	public void onDecorativeObjectSpawned(DecorativeObjectSpawned e)
	{
		object(e.getTile(), e.getDecorativeObject(), true);
	}

	@Subscribe
	public void onDecorativeObjectDespawned(DecorativeObjectDespawned e)
	{
		object(e.getTile(), e.getDecorativeObject(), false);
	}

	@Subscribe
	public void onItemSpawned(ItemSpawned e)
	{
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			camera.inScene(c -> c.itemChanged(e.getTile(), e.getItem(), e.getItem().getQuantity(), true));
		}
	}

	@Subscribe
	public void onItemQuantityChanged(ItemQuantityChanged e)
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		camera.inScene(c -> c.itemChanged(e.getTile(), e.getItem(), e.getOldQuantity(), false));
		camera.inScene(c -> c.itemChanged(e.getTile(), e.getItem(), e.getNewQuantity(), true));
	}

	@Subscribe
	public void onItemDespawned(ItemDespawned e)
	{
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			camera.inScene(c -> c.itemChanged(e.getTile(), e.getItem(), e.getItem().getQuantity(), false));
		}
	}

	private void object(Tile tile, TileObject object, boolean spawned)
	{
		// Scene-load spawns are part of the next whole scene.
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			camera.inScene(c -> c.objectChanged(tile, object, spawned));
		}
	}
}
