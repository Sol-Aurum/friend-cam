package friendcam.viewer;

import com.google.gson.JsonObject;
import friendcam.capture.MapSquares;
import friendcam.capture.RowTypes;
import java.awt.Dimension;
import java.awt.Image;
import java.awt.Rectangle;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.OverlayManager;

/** One camera window. Everything here runs on the client thread except drawing, which FramePainter hands to a worker. */
public final class LiveViewer
{
	/** Remembers where cameras were between one and the next. */
	public interface Frame
	{
		boolean out();

		void out(boolean out);

		/** Null when it has not been moved. */
		Rectangle bounds();

		void bounds(Rectangle bounds);

		Image icon();

		/** The window in the game, and which way the camera was left looking. Null or empty when never moved. */
		Rectangle window();

		void window(Rectangle window);

		String view();

		void view(String view);
	}

	/** Rows that change neither the floor nor the scenery. */
	private static final Set<String> FIGURES = Set.of(RowTypes.LIFECYCLE, RowTypes.PRESENCE, RowTypes.APPEARANCE,
		RowTypes.POSITION,
		RowTypes.POSES, RowTypes.MOTION, "osrs.npc_variant", "osrs.projectile", "osrs.graphics", "osrs.ground_items",
		"friendcam.time", "friendcam.end",
		RowTypes.HEADS, RowTypes.HIT, RowTypes.VIEW, RowTypes.STATS, RowTypes.INVENTORY, RowTypes.EQUIPMENT);
	/** Rows that change scenery but not the floor. */
	private static final Set<String> SCENERY = Set.of(RowTypes.OBJECT, RowTypes.BOAT, RowTypes.MAP);
	/** A whole take can be waiting when someone tunes in late. */
	private static final int CHUNKS_A_TICK = 8;
	/** Older takes are dropped, so that nothing piles up while the player is logged out. */
	static final int MAX_TAKES = 3;

	/** A self-contained stretch of the friend's play. */
	private final class Take
	{
		final long id;
		final FootageReader reader = new FootageReader(squares);
		final Deque<List<JsonObject>> waiting = new ArrayDeque<>();
		Footage footage;
		/** The last chunk has been read / has arrived. */
		boolean sealed, lastArrived;

		Take(long id)
		{
			this.id = id;
		}

		boolean ready()
		{
			return footage != null && footage.scenes.get(0).origin(0) != null;
		}

		double length()
		{
			return footage == null ? 0 : footage.duration;
		}
	}

	/** How long the game gets to fetch map files, before the friend is asked to send the scenery instead. */
	private static final double FETCH_S = 8;
	private final MapSquares squares;
	private long fetching;
	private volatile boolean whole;
	private final Client client;
	private final OverlayManager overlays;
	private final MouseManager mouse;
	private final FloatingOverlay window;
	private final FramePainter player;
	private final LiveClock clock = new LiveClock();
	private final Deque<Take> takes = new ArrayDeque<>();
	private final String name;
	private final Supplier<Picture> picture;
	private final LongSupplier nanos;
	/** Beyond these, a picture that isn't there yet, or has stopped, needs explaining. */
	private static final double SLOW_START_S = 45, STALLED_S = 1;
	private boolean closed;
	private String trouble = "";
	private long lastPlayed;

	public LiveViewer(Client client, OverlayManager overlays, MouseManager mouse, String name, Frame frame, Room room,
		Supplier<Picture> picture, Runnable onClose, LongSupplier nanos)
	{
		this.client = client;
		squares = MapSquares.of(client);
		this.overlays = overlays;
		this.mouse = mouse;
		this.name = name;
		this.picture = picture;
		this.nanos = nanos;
		window = new FloatingOverlay(() -> client.isStretchedEnabled() ? client.getRealDimensions()
			: new Dimension(client.getCanvasWidth(), client.getCanvasHeight()), frame, room, onClose);
		player = new FramePainter(client, window, room.worker);
		lastPlayed = nanos.getAsLong();
		window.label(name, "");
		explain();
		overlays.add(window);
		mouse.registerMouseListener(window);
		mouse.registerMouseWheelListener(window);
	}

	/** Moves it out of the game, if it is there. */
	public void popOut()
	{
		window.popOut();
	}

	/** Chunks arrive in order, take by take. */
	public void chunk(long takeId, List<JsonObject> rows, boolean last)
	{
		if (closed)
		{
			return;
		}
		Take take = takes.peekLast();
		if (take == null || take.id != takeId)
		{
			// The friend's client vanished without closing its take.
			if (take != null)
			{
				take.lastArrived = true;
			}
			takes.add(take = new Take(takeId));
			if (takes.size() > MAX_TAKES)
			{
				takes.removeFirst();
				if (clock.jumps() > 0)
				{
					clock.next();
				}
			}
		}
		take.waiting.add(rows);
		take.lastArrived |= last;
	}

	/** Chunks were missed: forget them and start again from whatever comes next. */
	public void skipTo(long takeId)
	{
		for (Take take : takes)
		{
			if (take.id < takeId)
			{
				take.lastArrived = true;
			}
		}
	}

	/** Once a client tick, logged in. */
	public void tick() throws IOException
	{
		if (closed)
		{
			return;
		}
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			advance();
			explain();
		}
		else if (client.getGameState() == GameState.LOGIN_SCREEN)
		{
			stopped("Log in to keep watching");
		}
	}

	/** Whether the friend has to send all scenery, as the game files here don't have it. */
	public boolean whole()
	{
		return whole;
	}

	/** Why no more is coming, or empty. */
	public void trouble(String why)
	{
		trouble = why;
	}

	/** What is still in hand plays on before any trouble shows. */
	private void explain()
	{
		if (clock.playing())
		{
			lastPlayed = nanos.getAsLong();
			window.trouble("");
			window.label(name, behind(takes.peekFirst()));
			return;
		}
		boolean started = clock.jumps() > 0;
		double waited = (nanos.getAsLong() - lastPlayed) / 1e9;
		if (started && waited < STALLED_S)
		{
			return;
		}
		stopped(!trouble.isEmpty() ? trouble
			: !started && waited < SLOW_START_S ? "Starting camera..."
				: clock.settling() && waited < SLOW_START_S ? "Changing delay..." : "Waiting for " + name + "'s camera...");
	}

	private void stopped(String why)
	{
		window.trouble(why);
		window.label(name, clock.jumps() > 0 ? "Not live" : "");
	}

	private void advance() throws IOException
	{
		read();
		Take now = takes.peekFirst();
		if (now == null)
		{
			return;
		}
		if (!now.ready())
		{
			if (now.sealed)
			{
				takes.removeFirst();
			}
			return;
		}
		double after = 0, pace = 0;
		for (Take take : takes)
		{
			if (take != now)
			{
				after += take.length();
			}
			// The newest footage knows best.
			if (take.footage != null)
			{
				pace = take.footage.pace;
			}
		}
		clock.pace(pace);
		clock.tick(now.length(), after, now.sealed, nanos.getAsLong());
		if (now.sealed && clock.time() >= now.length() && takes.size() > 1)
		{
			Take next = new ArrayList<>(takes).get(1);
			if (next.ready())
			{
				takes.removeFirst();
				clock.next();
				now = next;
			}
			else if (next.sealed)
			{
				takes.remove(next);
			}
		}
		if (clock.jumps() > 0)
		{
			player.draw(now.footage, clock, picture.get());
		}
	}

	/** A take's id is the time it began on the friend's computer, whose clock may be a little off. */
	private String behind(Take take)
	{
		long seconds = Math.round((System.currentTimeMillis() - take.id) / 1000.0 - clock.time());
		return seconds < 0 || seconds > 120 ? "Playing" : seconds + " s behind";
	}

	/** A few chunks a tick, and only while the worker is not drawing from the same footage. */
	private void read() throws IOException
	{
		if (!player.idle())
		{
			return;
		}
		for (Take take : takes)
		{
			List<JsonObject> rows = new ArrayList<>();
			for (int i = 0; i < CHUNKS_A_TICK && !take.waiting.isEmpty() && fetched(take.waiting.peek()); i++)
			{
				rows.addAll(take.waiting.poll());
			}
			if (!rows.isEmpty())
			{
				take.footage = take.reader.append(rows);
				if (take == takes.peekFirst())
				{
					grown(rows);
				}
			}
			take.sealed = take.lastArrived && take.waiting.isEmpty();
			if (!rows.isEmpty() || !take.waiting.isEmpty())
			{
				return;
			}
		}
	}

	/** False while the game may still be fetching map files for these rows. */
	private boolean fetched(List<JsonObject> rows)
	{
		for (JsonObject row : rows)
		{
			if (whole || !RowTypes.MAP.equals(row.get("type").getAsString()))
			{
				continue;
			}
			Boolean has = has(row);
			if (has == null)
			{
				long now = nanos.getAsLong();
				fetching = fetching == 0 ? now : fetching;
				if (now - fetching < FETCH_S * 1e9)
				{
					return false;
				}
			}
			whole = !Boolean.TRUE.equals(has);
			fetching = 0;
		}
		return true;
	}

	private Boolean has(JsonObject row)
	{
		try
		{
			return FootageReader.has(squares, row.getAsJsonObject("payload"));
		}
		catch (RuntimeException invalid)
		{
			// The reader turns it down with a message.
			return Boolean.TRUE;
		}
	}

	private void grown(List<JsonObject> rows)
	{
		boolean scenery = false, floor = false;
		for (JsonObject row : rows)
		{
			String type = row.get("type").getAsString();
			scenery |= !FIGURES.contains(type);
			floor |= !FIGURES.contains(type) && !SCENERY.contains(type);
		}
		player.grown(scenery, floor);
	}

	public void close()
	{
		if (closed)
		{
			return;
		}
		closed = true;
		mouse.unregisterMouseListener(window);
		mouse.unregisterMouseWheelListener(window);
		overlays.remove(window);
		window.close();
		takes.clear();
	}
}
