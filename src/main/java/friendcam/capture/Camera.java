package friendcam.capture;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.WorldView;

/**
 * Films the local player in takes. Each take opens with the whole scene and stands alone, so someone tuning in only
 * needs the current one. Client thread only.
 */
public final class Camera
{
	/** Runs on the client thread; packing and sending belong on another. */
	public interface Sink
	{
		void chunk(ChunkWriter writer, long take, int number, List<JsonObject> rows, boolean last);
	}

	/** Game ticks in a chunk. Fewer than two would not fit in the 200 chunks a relay takes; much longer upsets its timeouts. */
	public static final int LEAST = 2, USUAL = 8, MOST = 16;
	private static final double TAKE_S = 180, TICK_S = .6;
	private final Client client;
	private final Gson gson;
	private final Sink sink;
	private final LongSupplier nanos, wall;
	private final MapSquares squares;
	private SceneCapture capture;
	private ChunkWriter writer;
	private SceneIdentity scene;
	private boolean paced, rediscover, whole, stats, inventory, equipment;
	private long take;
	private int number, ticks = USUAL;
	private double cutAt;

	public Camera(Client client, Gson gson, Sink sink, LongSupplier nanos)
	{
		this(client, gson, sink, nanos, System::currentTimeMillis);
	}

	/** Tests drive the clocks. */
	Camera(Client client, Gson gson, Sink sink, LongSupplier nanos, LongSupplier wall)
	{
		this.client = client;
		this.gson = gson;
		this.sink = sink;
		this.nanos = nanos;
		this.wall = wall;
		squares = MapSquares.of(client);
	}

	/** What to film beside the picture. */
	public void sharing(boolean stats, boolean inventory, boolean equipment)
	{
		this.stats = stats;
		this.inventory = inventory;
		this.equipment = equipment;
	}

	/** Whether to film all scenery, for someone whose game files don't match. It takes a new take to tell them. */
	public void whole(boolean all)
	{
		if (all && !whole)
		{
			stop("scenery is wanted");
		}
		whole = all;
	}

	/** Game ticks between uploads. A change is sent at once, as viewers need to know. */
	public void every(int ticks)
	{
		int next = Math.max(LEAST, Math.min(MOST, ticks));
		paced |= next != this.ticks;
		this.ticks = next;
	}

	public boolean rolling()
	{
		return capture != null;
	}

	/** Once a game tick, after the game has moved everyone. */
	public void gameTick(boolean wanted)
	{
		if (!wanted || client.getGameState() != GameState.LOGGED_IN)
		{
			stop("not watched");
			return;
		}
		if (capture != null && (capture.exhausted() || capture.seconds() >= TAKE_S))
		{
			stop("next take");
		}
		if (capture == null && !start())
		{
			return;
		}
		WorldView view = client.getTopLevelWorldView();
		SceneIdentity here = SceneIdentity.of(view);
		if (!here.equals(scene))
		{
			scene = here;
			capture.sceneChanged(view);
			rediscover = true;
		}
		boolean opening = rediscover;
		if (capture.tick(rediscover))
		{
			rediscover = false;
		}
		capture.personal(stats, inventory, equipment);
		if (opening)
		{
			capture.opening();
		}
		double now = capture.seconds();
		// Half a tick early, as ticks are never exactly on time.
		if (capture.opened() && (paced || now - cutAt >= (ticks - .5) * TICK_S))
		{
			cut(false);
		}
	}

	public void clientTick()
	{
		if (capture != null && !rediscover && client.getGameState() == GameState.LOGGED_IN)
		{
			capture.clientTick();
		}
	}

	private boolean start()
	{
		Player me = client.getLocalPlayer();
		WorldView view = client.getTopLevelWorldView();
		if (me == null || view == null)
		{
			return false;
		}
		scene = SceneIdentity.of(view);
		writer = new ChunkWriter(gson);
		capture = new SceneCapture(client, writer, scene.dimension(), TAKE_S * 2, whole ? null : squares);
		capture.clock().source(nanos);
		capture.start();
		number = 0;
		cutAt = 0;
		rediscover = true;
		return true;
	}

	public void stop(String why)
	{
		if (capture == null)
		{
			return;
		}
		capture.finish(why);
		cut(true);
		capture = null;
		writer = null;
	}

	private void cut(boolean last)
	{
		cutAt = capture.seconds();
		paced = false;
		List<JsonObject> rows = writer.cut(ticks * TICK_S);
		// Nothing was ever filmed: there is no take to close.
		if (rows.isEmpty() && number == 0)
		{
			return;
		}
		// A take is named after the moment it began, which is after the welcome screen closed. Later takes always sort
		// after earlier ones, also across a restart.
		if (number == 0)
		{
			take = Math.max(take + 1, wall.getAsLong() - Math.round(capture.seconds() * 1000));
		}
		sink.chunk(writer, take, number++, rows, last);
	}

	/** A scene load is written out whole on the next tick. */
	public void loading()
	{
		rediscover = true;
	}

	/** Events that matter before the first scene is written. */
	public void any(Consumer<SceneCapture> event)
	{
		if (capture != null)
		{
			event.accept(capture);
		}
	}

	/** Events that belong to a scene already written. */
	public void inScene(Consumer<SceneCapture> event)
	{
		if (capture != null && !rediscover)
		{
			event.accept(capture);
		}
	}
}
