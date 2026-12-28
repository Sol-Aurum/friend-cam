// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.DecorativeObject;
import net.runelite.api.Deque;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.GraphicsObject;
import net.runelite.api.HeadIcon;
import net.runelite.api.Hitsplat;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.Point;
import net.runelite.api.Projectile;
import net.runelite.api.Scene;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.WorldEntity;
import net.runelite.api.DynamicObject;
import net.runelite.api.Renderable;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SceneCapture
{
	private static final int MAX_SCENE_OBJECTS = 40_000;
	private static final int MAX_SCENE_ITEMS = 10_000;
	private static final int MAX_OBJECT_EVENTS = 50_000;
	private static final int MAX_POSES = 800_000;
	private static final int MAX_EVENTS = 10_000;
	private static final int MAX_NPC_ACTORS = 8192;
	private static final int MAX_PLAYER_ACTORS = 8192;
	private static final int TRACKED_PER_TICK = 1024;
	/** How far from the player, in tiles, figures and effects are filmed. */
	static final int REACH = 12;
	private static final int MAX_MOTION = 600_000;
	/** Boats written a scene, and objects a boat: a harbour full of other players' boats stays bounded. */
	private static final int MAX_BOATS = 24, MAX_BOAT_OBJECTS = 512, MAX_BOAT_ROWS = 20_000;
	private static final int OBJECT_CHUNK = 512;
	private static final double MAX_SECONDS = 1200;
	private static final String PLAYER = "player";
	static final int KIND_GAME = 0, KIND_WALL = 1, KIND_GROUND = 2, KIND_DECORATIVE = 3;
	/** The client's units in a tile. */
	private static final int TILE = 128;

	private static final Logger log = LoggerFactory.getLogger(SceneCapture.class);
	private final Client client;
	private final ChunkWriter writer;
	private final TakeClock clock;
	private List<Actor> crowdActors = Collections.emptyList();
	/** The IDs of crowdActors as last written. */
	private Set<String> crowdIds = new HashSet<>();
	private final Set<Actor> presentActors = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<Actor, String> actorIds = new IdentityHashMap<>();
	private final Set<String> leftIds = new HashSet<>();
	// Per baselined tile, the sorted signatures of the objects written for it; absent means empty.
	private final Map<Long, long[]> sceneObjects = new HashMap<>();
	private final MapSquares squares;
	/** This scene's scenery has been written, or is written in full. */
	private boolean mapped;
	// One lookup per changing definition each game tick, even when many tiles use it.
	private final Map<Integer, ChangingObject> changingObjects = new LinkedHashMap<>();
	private final Set<String> actors = new HashSet<>();
	private final Map<String, Integer> appearance = new HashMap<>();
	private final Map<String, Integer> shownNpc = new HashMap<>();
	/** Real names never leave this map. */
	private final Map<String, String> pseudonyms = new HashMap<>();
	private final double maxSeconds;
	private int poseCount;
	private int motionCount;
	private int graphicCount;
	private int projectileCount;
	/** Projectiles already written: RuneLite reports each one on every frame it moves. */
	private final Map<Projectile, Boolean> projectilesSeen = new WeakHashMap<>();
	private final Map<GraphicsObject, Integer> sceneGraphics = new IdentityHashMap<>();
	private final Map<GraphicsObject, Boolean> drawnGraphics = new IdentityHashMap<>();
	private final Map<String, long[]> lastMotion = new HashMap<>();
	/** Unlike the last motion, kept through scene changes: the viewer adds up every difference in the footage. */
	private final Movement movement = new Movement();
	/** Movement is sampled every other client tick, 25 times a second. The viewer fills in between. */
	private boolean sampled;
	/** Each boat's objects as last written, by its world view's id; present once its scene is written. */
	private final Map<Integer, String> boatScenes = new HashMap<>();
	/** Boats with an object spawned or despawned on deck since their scene was written. */
	private final Set<Integer> boatsChanged = new HashSet<>();
	/**
	 * Per boat, its deck objects that the client animates as it is told (a cannon fires, then rests), with the
	 * animation each was written with: asked each tick, since a change of animation is no spawn or despawn.
	 */
	private final Map<Integer, List<Object[]>> boatAnimated = new HashMap<>();
	/** Each boat's pose as last written: x, y in 1/1000 tile, the +x direction in 1/1000, plane. */
	private final Map<Integer, long[]> boatPoses = new HashMap<>();
	/** Sprites the game draws over players' heads, one frame an icon. */
	private static final int PRAYERS = 440, SKULLS = 439;
	private static final int[] BARE = {-1, -1, -1, -1, -1, -1};
	private final Map<String, int[]> heads = new HashMap<>();
	private int[] sentView, sentStats, sentInventory, sentEquipment;
	private int hitCount, viewWait;
	private int boatRows;
	private int objectEvents;
	private int npcActors;
	private int playerActors;
	private int[] lastRegions = new int[0];
	private boolean running;
	private double sealedAt = -1;
	private boolean armed;

	/** Without map squares, all scenery is written. */
	SceneCapture(Client client, ChunkWriter writer, String dimension, double maxSeconds, MapSquares squares)
	{
		this.client = client;
		this.writer = writer;
		this.squares = squares;
		this.maxSeconds = Math.max(60, Math.min(MAX_SECONDS, maxSeconds));
		this.clock = new TakeClock(dimension, this.maxSeconds);
	}

	TakeClock clock()
	{
		return clock;
	}

	/**
	 * A projectile once, when it is first seen: what flies (a spot animation), from whom or where,
	 * at whom or where, and the client cycles it leaves and lands on, with the heights and slope the
	 * client arcs it by. Cycles are 20 ms; they are written as seconds after the row.
	 */
	public void projectile(Projectile projectile, Player me)
	{
		if (!opened() || projectile == null || projectilesSeen.containsKey(projectile))
		{
			return;
		}
		projectilesSeen.put(projectile, Boolean.TRUE);
		Actor source = projectile.getSourceActor(), target = projectile.getTargetActor();
		String sourceId = eventId(source, me), targetId = eventId(target, me);
		WorldPoint from = projectile.getSourcePoint(), to = projectile.getTargetPoint();
		if (sourceId == null && targetId == null && !near(me, from) && !near(me, to))
		{
			return;
		}
		if (projectileCount >= MAX_EVENTS)
		{
			return;
		}
		double now = clock.time();
		int cycle = client.getGameCycle();
		JsonObject payload = new JsonObject();
		payload.addProperty("graphic", projectile.getId());
		if (sourceId != null)
		{
			payload.addProperty("source", sourceId);
		}
		if (targetId != null)
		{
			payload.addProperty("target", targetId);
		}
		if (from != null)
		{
			payload.add("from", point(from));
		}
		if (to != null)
		{
			payload.add("to", point(to));
		}
		// Seconds after this row's own time, so that moving the row moves these with it.
		payload.addProperty("start_in", (projectile.getStartCycle() - cycle) * 0.02);
		payload.addProperty("end_in", (projectile.getEndCycle() - cycle) * 0.02);
		payload.addProperty("start_height", projectile.getStartHeight());
		payload.addProperty("end_height", projectile.getEndHeight());
		payload.addProperty("slope", projectile.getSlope());
		payload.addProperty("start_pos", projectile.getStartPos());
		if (emit("osrs.projectile", now, payload, sourceId == null ? PLAYER : sourceId))
		{
			projectileCount++;
		}
	}

	private boolean near(Player me, WorldPoint there)
	{
		WorldPoint at = me == null ? null : onMap(me);
		return at != null && there != null && at.distanceTo2D(there) <= REACH;
	}

	/** The id an event row names actor by, null when it is not filmed. */
	private String eventId(Actor actor, Player me)
	{
		return actor == null ? null : actor == me ? PLAYER : eventActor(actor, me) ? idOf(actor) : null;
	}

	private static JsonArray point(WorldPoint point)
	{
		return point(point.getX(), point.getY(), point.getPlane());
	}

	private static JsonArray point(int x, int y, int plane)
	{
		JsonArray at = new JsonArray();
		at.add(x);
		at.add(y);
		at.add(plane);
		return at;
	}

	private boolean eligible(Actor actor, Player me)
	{
		if (actor == null || me == null)
		{
			return false;
		}
		if (actor == me)
		{
			return true;
		}
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		WorldPoint at = onMap(me);
		return view != null && at != null && tracked(actor)
			&& new Bounds(view, at).holds(actor, onMap(actor));
	}

	/** Players and NPCs; a player without a name has not loaded yet. */
	private static boolean tracked(Actor actor)
	{
		return actor instanceof NPC || (actor instanceof Player && actor.getName() != null);
	}

	/** The loaded scene and the player's plane, read once for a pass over the actors. */
	private static final class Bounds
	{
		final int baseX, baseY, sizeX, sizeY, plane;
		final WorldPoint middle;

		Bounds(WorldView view, WorldPoint at)
		{
			baseX = view.getBaseX();
			baseY = view.getBaseY();
			sizeX = view.getSizeX();
			sizeY = view.getSizeY();
			plane = at.getPlane();
			middle = at;
		}

		/** Near the player, by the nearest tile the figure stands on. */
		boolean holds(Actor actor, WorldPoint here)
		{
			if (!loaded(here))
			{
				return false;
			}
			NPCComposition shape = actor instanceof NPC ? ((NPC) actor).getTransformedComposition() : null;
			int beyond = shape == null ? 0 : Math.max(0, shape.getSize() - 1);
			return away(middle.getX(), here.getX(), beyond) <= REACH
				&& away(middle.getY(), here.getY(), beyond) <= REACH;
		}

		private static int away(int from, int start, int beyond)
		{
			return Math.max(start - from, from - start - beyond);
		}

		/** In the loaded scene on the player's plane; not an on-screen check. */
		private boolean loaded(WorldPoint here)
		{
			if (here == null || here.getPlane() != plane)
			{
				return false;
			}
			int x = here.getX() - baseX, y = here.getY() - baseY;
			return x >= 0 && y >= 0 && x < sizeX && y < sizeY;
		}
	}

	/** Event actors must have a presence and initial pose before they are referenced. */
	private boolean eventActor(Actor actor, Player me)
	{
		if (!eligible(actor, me))
		{
			return false;
		}
		if (actor == me)
		{
			return true;
		}
		String id = idOf(actor);
		if (actors.contains(id))
		{
			return true;
		}
		double t = clock.time();
		int npcId = -1;
		if (actor instanceof NPC)
		{
			NPC npc = (NPC) actor;
			npcId = npc.getId();
			if (!announce(id, npcId, shownNpcId(npc), t))
			{
				return false;
			}
			npcVariant(npc, id, t);
		}
		else
		{
			if (!announce(id, -1, -1, t))
			{
				return false;
			}
			appearance((Player) actor, id, t);
		}
		pose(actor, id, onMap(actor), t, npcId);
		return running;
	}

	/** Filming, past its first scene. */
	public boolean opened()
	{
		return running && !armed;
	}

	public double seconds()
	{
		return sealedAt >= 0 ? sealedAt : armed ? 0 : clock.time();
	}

	public void start()
	{
		running = true;
		armed = true;
	}

	private void open()
	{
		armed = false;
		clock.rebase();
		writer.open(header());
	}

	/** What the viewer needs to know before the first scene. */
	private JsonObject header()
	{
		JsonObject header = new JsonObject();
		header.addProperty("type", RowTypes.HEADER);
		header.addProperty("format", TakeClock.FORMAT);
		header.addProperty("game", TakeClock.GAME);
		JsonObject spatial = new JsonObject();
		spatial.addProperty("dimension", clock.dimension);
		header.add("spatial", spatial);
		JsonObject osrs = new JsonObject();
		osrs.addProperty("cache_revision", client.getRevision());
		header.add("osrs", osrs);
		return header;
	}

	/**
	 * Emit a scene boundary and reset coordinate-dependent baselines without closing the file.
	 * Mark actors as left so the viewer cannot interpolate between different scene spaces.
	 */
	public void sceneChanged(WorldView view)
	{
		String dimension = SceneIdentity.of(view).dimension();
		if (armed || !running)
		{
			clock.dimension = dimension;
			return;
		}
		double t = clock.time();
		for (String id : new HashSet<>(actorIds.values()))
		{
			if (!lifecycle(id, "left", t))
			{
				return;
			}
			leftIds.add(id);
		}
		presentActors.clear();
		actorIds.clear();
		crowdIds.clear();
		// The next scene introduces everyone again: what the viewer knows of a figure belongs to its scene.
		actors.clear();
		shownNpc.clear();
		lastMotion.clear();
		sceneGraphics.clear();
		heads.clear();
		sceneObjects.clear();
		mapped = false;
		changingObjects.clear();
		boatScenes.clear();
		boatsChanged.clear();
		boatPoses.clear();
		boatAnimated.clear();
		lastRegions = new int[0];
		clock.dimension = dimension;
		JsonObject scene = new JsonObject();
		scene.addProperty("dimension", dimension);
		emit(RowTypes.SCENE, t, scene, PLAYER);
	}

	public void actorSpawned(Actor actor)
	{
		if (actor != null)
		{
			presentActors.add(actor);
		}
	}

	public void actorDespawned(Actor actor)
	{
		presentActors.remove(actor);
		String id = actorIds.remove(actor);
		if (opened() && id != null && leftIds.add(id))
		{
			// Back on the same spot, they need a new sample.
			lastMotion.remove(id);
			lifecycle(id, "left", clock.time());
		}
	}

	/** Those still in the game but no longer near the player leave the picture. */
	private void outOfReach(double t)
	{
		Set<String> now = new HashSet<>();
		for (Actor actor : crowdActors)
		{
			now.add(idOf(actor));
		}
		for (String id : crowdIds)
		{
			if (!now.contains(id) && leftIds.add(id))
			{
				lastMotion.remove(id);
				lifecycle(id, "left", t);
			}
		}
		crowdIds = now;
	}

	private boolean lifecycle(String id, String state, double t)
	{
		JsonObject payload = new JsonObject();
		payload.addProperty("actor_id", id);
		payload.addProperty("state", state);
		return emit(RowTypes.LIFECYCLE, t, payload, id);
	}

	private void seedActors(WorldView view)
	{
		presentActors.clear();
		actorIds.clear();
		for (NPC npc : view.npcs())
		{
			actorSpawned(npc);
		}
		for (Player player : view.players())
		{
			actorSpawned(player);
		}
		// The crew of a Sailing boat live in the boat's own world view, not the map's, and a scene load
		// does not spawn them again, so they are seeded from each boat's view.
		if (boats)
		{
			for (WorldEntity entity : view.worldEntities())
			{
				WorldView own = entity == null ? null : entity.getWorldView();
				if (own != null)
				{
					seedBoatActors(own);
				}
			}
		}
	}

	private void seedBoatActors(WorldView own)
	{
		IndexedObjectSet<? extends NPC> npcs = own.npcs();
		IndexedObjectSet<? extends Player> players = own.players();
		if (npcs != null)
		{
			for (NPC npc : npcs)
			{
				actorSpawned(npc);
			}
		}
		if (players != null)
		{
			for (Player player : players)
			{
				actorSpawned(player);
			}
		}
	}

	private boolean emit(String type, double t, JsonObject payload, String user)
	{
		return emit(type, t, payload, user, false);
	}

	private boolean emit(String type, double t, JsonObject payload, String user, boolean control)
	{
		if (armed || (!running && !control))
		{
			return false;
		}
		JsonObject row = clock.row(type, t, payload, user);
		if (writer.enqueue(row, control))
		{
			return true;
		}
		if (!control)
		{
			finish("too many rows waiting");
		}
		return false;
	}

	private static long key(int x, int plane, int y)
	{
		return (long) x << 34 | (long) plane << 32 | y;
	}

	/** False when the tick stopped early, so a pending scene load is retried. */
	public boolean tick(boolean rediscover)
	{
		if (!running)
		{
			return false;
		}
		double t = clock.time();
		if (!armed && checkLimit(t))
		{
			return false;
		}
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		Player me = client.getLocalPlayer();
		if (view == null || me == null || me.getWorldLocation() == null)
		{
			return false;
		}
		if (armed)
		{
			// Wait until the welcome screen closes; the loaded world is not yet animating.
			if (welcomeScreenUp())
			{
				return false;
			}
			open();
			t = clock.time();
			rediscover = true;
		}
		WorldPoint at = onMap(me);
		if (rediscover)
		{
			seedActors(view);
		}
		if (rediscover || !Arrays.equals(lastRegions, regions(view)))
		{
			region(view, t);
		}
		if (!running)
		{
			return false;
		}
		if (rediscover)
		{
			baselineScene(view, t);
		}
		else
		{
			changedImpostors(t);
		}
		if (!running)
		{
			return false;
		}
		if (boats)
		{
			boatScenes(view, t);
		}
		if (!running)
		{
			return false;
		}
		appearance(me, PLAYER, t);
		pose(me, PLAYER, at, t, -1);
		JsonArray crowd = new JsonArray(), changed = new JsonArray();
		head(changed, me, PLAYER);
		crowdActors = inThePicture(view, me, at);
		outOfReach(t);
		for (Actor other : crowdActors)
		{
			String id = idOf(other);
			if (other instanceof NPC)
			{
				NPC npc = (NPC) other;
				if (announce(id, npc.getId(), shownNpcId(npc), t))
				{
					npcVariant(npc, id, t);
					crowdPose(crowd, npc, id, onMap(npc), npc.getId());
					head(changed, npc, id);
				}
			}
			else
			{
				Player player = (Player) other;
				if (announce(id, -1, -1, t))
				{
					appearance(player, id, t);
					crowdPose(crowd, player, id, onMap(player), -1);
					head(changed, player, id);
				}
			}
		}
		if (crowd.size() > 0)
		{
			if (poseCount + crowd.size() > MAX_POSES)
			{
				finish("pose limit");
				return false;
			}
			JsonObject payload = new JsonObject();
			payload.add("poses", crowd);
			if (emit(RowTypes.POSES, t, payload, PLAYER))
			{
				poseCount += crowd.size();
			}
		}
		if (changed.size() > 0)
		{
			JsonObject payload = new JsonObject();
			payload.add("heads", changed);
			emit(RowTypes.HEADS, t, payload, PLAYER);
		}
		return true;
	}

	/** What the game shows over a head: [id, health ratio, health scale, lower icon's sprite, its frame, upper icon's sprite, its frame]. */
	private void head(JsonArray changed, Actor actor, String id)
	{
		int[] now = BARE.clone();
		now[0] = actor.getHealthScale() > 0 ? actor.getHealthRatio() : -1;
		now[1] = now[0] < 0 ? -1 : actor.getHealthScale();
		if (actor instanceof Player)
		{
			// The game puts the prayer above the skull.
			now[3] = Math.max(-1, ((Player) actor).getSkullIcon());
			now[5] = prayer(((Player) actor).getOverheadIcon());
			if (now[3] >= 0)
			{
				now[2] = SKULLS;
			}
			if (now[5] >= 0)
			{
				now[4] = PRAYERS;
			}
		}
		else if (actor instanceof NPC)
		{
			int[] archives = ((NPC) actor).getOverheadArchiveIds();
			short[] sprites = archives == null ? null : ((NPC) actor).getOverheadSpriteIds();
			for (int i = 0, at = 2; sprites != null && i < Math.min(archives.length, sprites.length) && at < 6; i++)
			{
				if (archives[i] < 0 || sprites[i] < 0)
				{
					continue;
				}
				now[at++] = archives[i];
				now[at++] = sprites[i];
			}
		}
		if (Arrays.equals(now, heads.getOrDefault(id, BARE)))
		{
			return;
		}
		heads.put(id, now);
		JsonArray entry = new JsonArray();
		entry.add(id);
		for (int value : now)
		{
			entry.add(value);
		}
		changed.add(entry);
	}

	/** The frame of the prayer sprite. By name, so a reordered enum cannot shift it. */
	private static int prayer(HeadIcon icon)
	{
		if (icon == null)
		{
			return -1;
		}
		switch (icon)
		{
			case MELEE:
				return 0;
			case RANGED:
				return 1;
			case MAGIC:
				return 2;
			case RETRIBUTION:
				return 3;
			case SMITE:
				return 4;
			case REDEMPTION:
				return 5;
			case RANGE_MAGE:
				return 6;
			case RANGE_MELEE:
				return 7;
			case MAGE_MELEE:
				return 8;
			case RANGE_MAGE_MELEE:
				return 9;
			case WRATH:
				return 10;
			case SOUL_SPLIT:
				return 11;
			case DEFLECT_MELEE:
				return 12;
			case DEFLECT_RANGE:
				return 13;
			case DEFLECT_MAGE:
				return 14;
			default:
				return -1;
		}
	}

	public void hitsplat(Actor target, Hitsplat splat, Player me)
	{
		if (!opened() || splat == null || hitCount >= MAX_EVENTS)
		{
			return;
		}
		String id = eventId(target, me);
		if (id == null)
		{
			return;
		}
		JsonObject payload = new JsonObject();
		payload.addProperty("on", id);
		payload.addProperty("type", splat.getHitsplatType());
		payload.addProperty("amount", splat.getAmount());
		payload.addProperty("for",
			Math.max(0, Math.min(150, splat.getDisappearsOnGameCycle() - client.getGameCycle())) * 0.02);
		if (emit(RowTypes.HIT, clock.time(), payload, PLAYER))
		{
			hitCount++;
		}
	}

	/** The player's own numbers and belongings, if they share them. */
	void personal(boolean stats, boolean inventory, boolean equipment)
	{
		if (!opened())
		{
			return;
		}
		int[] now = !stats ? new int[0]
			: new int[]{
					client.getBoostedSkillLevel(Skill.HITPOINTS), client.getRealSkillLevel(Skill.HITPOINTS),
					client.getBoostedSkillLevel(Skill.PRAYER), client.getRealSkillLevel(Skill.PRAYER),
					client.getEnergy() / 100, client.getVarpValue(VarPlayerID.SA_ENERGY) / 10};
		sentStats = state(RowTypes.STATS, now, sentStats);
		sentInventory = state(RowTypes.INVENTORY, !inventory ? new int[0] : slots(28, InventoryID.INV), sentInventory);
		sentEquipment = state(RowTypes.EQUIPMENT, !equipment ? new int[0] : slots(14, InventoryID.WORN), sentEquipment);
	}

	/** An item and how many for each slot, or -1 and 0. */
	private int[] slots(int count, int id)
	{
		ItemContainer container = client.getItemContainer(id);
		Item[] items = container == null ? new Item[0] : container.getItems();
		int[] all = new int[count * 2];
		for (int i = 0; i < count; i++)
		{
			boolean empty = i >= items.length || items[i] == null || items[i].getId() < 0
				|| items[i].getQuantity() <= 0;
			all[i * 2] = empty ? -1 : items[i].getId();
			all[i * 2 + 1] = empty ? 0 : items[i].getQuantity();
		}
		return all;
	}

	/** Writes values that changed. Never having had any is not a change. */
	private int[] state(String type, int[] now, int[] sent)
	{
		if (sent == null ? now.length == 0 : Arrays.equals(now, sent))
		{
			return sent;
		}
		JsonObject payload = new JsonObject();
		payload.add("at", ints(now));
		return emit(type, clock.time(), payload, PLAYER) ? now : sent;
	}

	/** Which way the player looks, and from how far for the same size in the viewer's picture: ten times a second at most. */
	private void view(Player me)
	{
		if (++viewWait < 5)
		{
			return;
		}
		viewWait = 0;
		LocalPoint at = localOnMap(me);
		int scale = client.getScale(), height = client.getViewportHeight();
		if (at == null || scale <= 0 || height <= 0)
		{
			return;
		}
		double x = client.getCameraFpX() - at.getX(), y = client.getCameraFpY() - at.getY();
		// The whole-number versions are in finer units than the rest of the game's angles; these are radians.
		double pitch = client.getCameraFpPitch();
		// Along the line of sight, so what the camera is pointed at beside the player doesn't count.
		double yaw = client.getCameraFpYaw();
		double ground = x * Math.sin(yaw) - y * Math.cos(yaw);
		double away = ground / Math.max(.2, Math.cos(pitch));
		int distance = (int) Math.max(0, Math.min(20_000, away * height / scale));
		sentView = state(RowTypes.VIEW, new int[]{(int) Math.round(yaw * 1024 / Math.PI) & 2047,
				(int) Math.round(pitch * 1024 / Math.PI), distance},
			sentView);
	}

	private boolean welcomeScreenUp()
	{
		Widget screen = client.getWidget(InterfaceID.WelcomeScreen.UNIVERSE);
		return screen != null && !screen.isHidden();
	}

	/** The first look at a scene, which always has everyone in it. */
	public void opening()
	{
		sampled = false;
		clientTick();
	}

	public void clientTick()
	{
		if (!opened())
		{
			return;
		}
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		Player me = client.getLocalPlayer();
		if (view == null || me == null || me.getWorldLocation() == null)
		{
			return;
		}
		WorldPoint at = onMap(me);
		view(me);
		if (!running)
		{
			return;
		}
		sceneEffects(view, at);
		if (!running)
		{
			return;
		}
		sampled = !sampled;
		if (sampled)
		{
			movement(view, me, at);
		}
	}

	private void movement(WorldView view, Player me, WorldPoint at)
	{
		Bounds bounds = new Bounds(view, at);
		motionSample(me, PLAYER, at, bounds);
		for (Actor other : crowdActors)
		{
			String id = idOf(other);
			if (!presentActors.contains(other) || !actors.contains(id))
			{
				continue;
			}
			WorldPoint here = onMap(other);
			if (other == me || (tracked(other) && bounds.holds(other, here)))
			{
				motionSample(other, id, here, bounds);
			}
		}
		JsonArray boatSamples = boats ? boatPoses(view) : new JsonArray();
		int count = movement.waiting() + boatSamples.size();
		if (count == 0)
		{
			return;
		}
		if (motionCount + count > MAX_MOTION)
		{
			finish("motion limit");
			return;
		}
		JsonObject payload = new JsonObject();
		movement.take(payload);
		if (boatSamples.size() > 0)
		{
			payload.add("boats", boatSamples);
		}
		if (emit(RowTypes.MOTION, clock.time(), payload, PLAYER))
		{
			motionCount += count;
		}
	}

	private void sceneEffects(WorldView view, WorldPoint at)
	{
		int plane = at.getPlane();
		double t = clock.time();
		Deque<GraphicsObject> graphics = view.getGraphicsObjects();
		int cycle = client.getGameCycle();
		if (sameGraphics(graphics, view, at, cycle))
		{
			return;
		}
		Map<GraphicsObject, Integer> visible = new IdentityHashMap<>();
		JsonArray started = new JsonArray(), ended = new JsonArray();
		int scanned = 0;
		if (graphics != null)
		{
			for (GraphicsObject graphic : graphics)
			{
				if (++scanned > 4096)
				{
					finish("scene effect limit");
					return;
				}
				LocalPoint local = graphic.getLocation();
				if (!drawn(graphic, view, at, cycle))
				{
					continue;
				}
				Integer key = sceneGraphics.get(graphic);
				if (key == null)
				{
					if (graphicCount >= MAX_EVENTS)
					{
						finish("scene effect limit");
						return;
					}
					key = ++graphicCount;
					JsonArray sample = new JsonArray();
					sample.add(key);
					sample.add(graphic.getId());
					sample.add(view.getBaseX() + local.getX() / 128.0);
					sample.add(view.getBaseY() + local.getY() / 128.0);
					sample.add(plane);
					sample.add(-graphic.getZ());
					sample.add(Math.max(0, graphic.getAnimationFrame()));
					started.add(sample);
				}
				visible.put(graphic, key);
			}
		}
		for (Map.Entry<GraphicsObject, Integer> entry : sceneGraphics.entrySet())
		{
			if (!visible.containsKey(entry.getKey()))
			{
				ended.add(entry.getValue());
			}
		}
		if (started.size() == 0 && ended.size() == 0)
		{
			return;
		}
		JsonObject payload = new JsonObject();
		payload.add("spawn", started);
		payload.add("end", ended);
		if (emit("osrs.graphics", t, payload, PLAYER))
		{
			sceneGraphics.clear();
			sceneGraphics.putAll(visible);
		}
	}

	/** True when the spot animations drawn are exactly the ones already written, so none starts or ends. */
	private boolean sameGraphics(Deque<GraphicsObject> graphics, WorldView view, WorldPoint at, int cycle)
	{
		drawnGraphics.clear();
		int scanned = 0;
		if (graphics != null)
		{
			for (GraphicsObject graphic : graphics)
			{
				if (++scanned > 4096)
				{
					return false;
				}
				if (!drawn(graphic, view, at, cycle))
				{
					continue;
				}
				if (!sceneGraphics.containsKey(graphic))
				{
					return false;
				}
				drawnGraphics.put(graphic, Boolean.TRUE);
			}
		}
		return drawnGraphics.size() == sceneGraphics.size();
	}

	/** One already written stays until it ends, also when the player walks away from it. */
	private boolean drawn(GraphicsObject graphic, WorldView view, WorldPoint at, int cycle)
	{
		LocalPoint local = graphic.getLocation();
		if (graphic.finished() || graphic.getLevel() != at.getPlane() || local == null
			|| graphic.getStartCycle() > cycle)
		{
			return false;
		}
		return sceneGraphics.containsKey(graphic)
			|| Math.abs(view.getBaseX() + (local.getX() >> 7) - at.getX()) <= REACH
				&& Math.abs(view.getBaseY() + (local.getY() >> 7) - at.getY()) <= REACH;
	}

	/** The actor's visible state when it changed; world is its tile, read this cycle. */
	private void motionSample(Actor actor, String id, WorldPoint world, Bounds bounds)
	{
		LocalPoint local = localOnMap(actor);
		if (local == null || world == null)
		{
			return;
		}
		int baseX = bounds.baseX, baseY = bounds.baseY;
		int x = local.getX(), y = local.getY(), plane = world.getPlane();
		int orientation = facing(actor), animation = actor.getAnimation();
		int frame = actor.getAnimationFrame(), poseAnimation = actor.getPoseAnimation();
		long[] previous = lastMotion.get(id);
		// The viewer advances animation frames from elapsed time.
		// Note when a frame goes back, to preserve animation restarts.
		if (previous != null && previous[0] == x && previous[1] == y && previous[2] == plane
			&& previous[3] == orientation && previous[4] == animation && previous[6] == poseAnimation
			&& frame >= previous[5]
			&& previous[7] == baseX && previous[8] == baseY)
		{
			previous[5] = frame;
			return;
		}
		long[] now = previous != null ? previous : new long[9];
		now[0] = x;
		now[1] = y;
		now[2] = plane;
		now[3] = orientation;
		now[4] = animation;
		now[5] = frame;
		now[6] = poseAnimation;
		now[7] = baseX;
		now[8] = baseY;
		if (previous == null)
		{
			lastMotion.put(id, now);
		}
		movement.add(id, tiles(baseX, x), tiles(baseY, y), orientation, animation, poseAnimation, plane, frame);
	}

	private static long tiles(int base, int local)
	{
		return Math.round((base + local / (double) TILE) * 1000);
	}

	private static int[] regions(WorldView view)
	{
		int[] regions = view.getMapRegions();
		return regions == null ? new int[0] : regions;
	}

	private void region(WorldView view, double t)
	{
		lastRegions = regions(view).clone();
		JsonObject payload = new JsonObject();
		payload.addProperty("instance", view.isInstance());
		emit(RowTypes.REGION, t, payload, PLAYER);
	}

	private List<Actor> inThePicture(WorldView view, Player me, WorldPoint at)
	{
		Bounds bounds = new Bounds(view, at);
		List<Actor> candidates = new ArrayList<>();
		// Distance in the high half, arrival in the low: the sort is stable, nearest first.
		long[] order = new long[presentActors.size()];
		for (Actor actor : presentActors)
		{
			if (actor == me || !tracked(actor))
			{
				continue;
			}
			WorldPoint here = onMap(actor);
			if (!bounds.holds(actor, here))
			{
				continue;
			}
			order[candidates.size()] = (long) at.distanceTo(here) << 32 | candidates.size();
			candidates.add(actor);
		}
		Arrays.sort(order, 0, candidates.size());
		List<Actor> found = new ArrayList<>(candidates.size());
		for (int i = 0; i < candidates.size(); i++)
		{
			found.add(candidates.get((int) order[i]));
		}
		return found.size() > TRACKED_PER_TICK ? found.subList(0, TRACKED_PER_TICK) : found;
	}

	/** The main world's view as this tick read it; set where a tick reads it. */
	private WorldView mainView;
	/** Whether any boat is loaded this tick: on land no actor pays for the boat lookup. */
	private boolean boats;

	private void seeBoats(WorldView view)
	{
		mainView = view;
		IndexedObjectSet<? extends WorldEntity> entities = view == null ? null : view.worldEntities();
		boats = entities != null && entities.iterator().hasNext();
	}

	/**
	 * The Sailing boat an actor stands on, or null on land. On a boat the client
	 * reports the actor in the boat's own world view, whose tiles sit far off the
	 * map (x near 15000); the boat's world entity places that view on the map.
	 */
	private WorldEntity boatOf(Actor actor)
	{
		if (!boats || actor == null)
		{
			return null;
		}
		WorldView own = actor.getWorldView();
		if (own == null || own == mainView || own.isTopLevel())
		{
			return null;
		}
		WorldView top = client.getTopLevelWorldView();
		if (top == null)
		{
			return null;
		}
		mainView = top;
		for (WorldEntity entity : top.worldEntities())
		{
			if (entity != null && entity.getWorldView() == own)
			{
				return entity;
			}
		}
		return null;
	}

	/** The actor's local point in the main world's scene, carried off its boat when it is on one. */
	private LocalPoint localOnMap(Actor actor)
	{
		LocalPoint local = actor.getLocalLocation();
		WorldEntity boat = local == null ? null : boatOf(actor);
		if (boat == null)
		{
			return local;
		}
		LocalPoint main = boat.transformToMainWorld(local);
		return main != null ? main : local;
	}

	/** The map tile the actor stands on: its own tile on land, the tile under it on a boat. */
	private WorldPoint onMap(Actor actor)
	{
		WorldPoint at = actor.getWorldLocation();
		WorldEntity boat = at == null ? null : boatOf(actor);
		if (boat == null || mainView == null)
		{
			return at;
		}
		LocalPoint local = actor.getLocalLocation();
		LocalPoint main = local == null ? null : boat.transformToMainWorld(local);
		return main == null ? at : WorldPoint.fromLocal(mainView, main.getX(), main.getY(), mainView.getPlane());
	}

	/** The actor's facing on the map: on a boat its facing on deck turned by the boat's heading. */
	private int facing(Actor actor)
	{
		WorldEntity boat = boatOf(actor);
		int orientation = actor.getCurrentOrientation();
		return boat == null ? orientation : (orientation + boat.getOrientation()) & 2047;
	}

	/**
	 * Each loaded boat's own scene, written when it is first seen and again when something on deck changed:
	 * its objects in the boat's own tiles (the land's object entries, x and y counted from the boat scene's
	 * corner) and, the first time, its ground as osrs.ground lays it out. "gone" when it unloads.
	 * Where the boat stands is in each osrs.motion row (`boatPoses`).
	 */
	private void boatScenes(WorldView top, double t)
	{
		Set<Integer> loaded = new HashSet<>();
		for (WorldEntity entity : top.worldEntities())
		{
			WorldView own = entity == null ? null : entity.getWorldView();
			if (own == null)
			{
				continue;
			}
			int id = own.getId();
			loaded.add(id);
			boolean known = boatScenes.containsKey(id);
			if (known && animationsChanged(id))
			{
				boatsChanged.add(id);
			}
			if ((known && !boatsChanged.remove(id)) || (!known && boatScenes.size() >= MAX_BOATS))
			{
				continue;
			}
			// A boat that loads after the scene did brings its crew with it.
			if (!known)
			{
				seedBoatActors(own);
			}
			if (!boatScene(own, id, !known, t))
			{
				return;
			}
		}
		for (Integer id : new ArrayList<>(boatScenes.keySet()))
		{
			if (loaded.contains(id))
			{
				continue;
			}
			boatScenes.remove(id);
			boatPoses.remove(id);
			boatsChanged.remove(id);
			boatAnimated.remove(id);
			if (!emitBoat(boatRow(id, "gone"), t))
			{
				return;
			}
		}
	}

	private boolean boatScene(WorldView own, int id, boolean first, double t)
	{
		Scene scene = own.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		if (tiles == null)
		{
			return true;
		}
		int sizeX = Math.min(own.getSizeX(), Constants.SCENE_SIZE),
			sizeY = Math.min(own.getSizeY(), Constants.SCENE_SIZE);
		JsonArray objects = new JsonArray();
		List<Found> here = new ArrayList<>();
		List<Object[]> animated = new ArrayList<>();
		for (int plane = 0; plane < tiles.length; plane++)
		{
			for (int sx = 0; sx < Math.min(sizeX, tiles[plane].length); sx++)
			{
				for (int sy = 0; sy < Math.min(sizeY, tiles[plane][sx].length); sy++)
				{
					Tile tile = tiles[plane][sx][sy];
					if (tile == null)
					{
						continue;
					}
					here.clear();
					anchoredObjects(tile, sx, sy, here);
					for (Found found : here)
					{
						if (objects.size() >= MAX_BOAT_OBJECTS)
						{
							continue;
						}
						JsonObject entry = entry(found.signature, sx, sy, plane);
						DynamicObject moving = dynamic(found.object);
						if (moving != null && animated.size() < MAX_BOAT_OBJECTS)
						{
							int animation = animationOf(moving);
							animated.add(new Object[]{moving, animation});
							if (animation >= 0)
							{
								entry.addProperty("animation", animation);
							}
						}
						objects.add(entry);
					}
				}
			}
		}
		boatAnimated.put(id, animated);
		String written = objects.toString();
		if (!first && written.equals(boatScenes.get(id)))
		{
			return true;
		}
		boatScenes.put(id, written);
		JsonObject payload = boatRow(id, "scene");
		payload.addProperty("size_x", sizeX);
		payload.addProperty("size_y", sizeY);
		payload.add("objects", objects);
		if (!emitBoat(payload, t))
		{
			return false;
		}
		if (!first)
		{
			return true;
		}
		for (JsonObject ground : GroundRows.of(own, sizeX, sizeY))
		{
			ground.addProperty("boat", "boat:" + id);
			ground.addProperty("scope", "ground");
			if (!emitBoat(ground, t))
			{
				return false;
			}
		}
		return true;
	}

	/** The object's renderable when the client animates it (a cannon, a brazier): what it is playing can change. */
	private static DynamicObject dynamic(TileObject object)
	{
		Renderable renderable = object instanceof GameObject ? ((GameObject) object).getRenderable() : null;
		return renderable instanceof DynamicObject ? (DynamicObject) renderable : null;
	}

	private static int animationOf(DynamicObject object)
	{
		net.runelite.api.Animation animation = object.getAnimation();
		return animation == null ? -1 : animation.getId();
	}

	/** Whether any animated object on this boat now plays something other than what was written. */
	private boolean animationsChanged(int id)
	{
		List<Object[]> animated = boatAnimated.get(id);
		if (animated == null)
		{
			return false;
		}
		for (Object[] held : animated)
		{
			if (animationOf((DynamicObject) held[0]) != (Integer) held[1])
			{
				return true;
			}
		}
		return false;
	}

	private JsonObject boatRow(int id, String scope)
	{
		JsonObject payload = new JsonObject();
		payload.addProperty("boat", "boat:" + id);
		payload.addProperty("scope", scope);
		return payload;
	}

	private boolean emitBoat(JsonObject payload, double t)
	{
		if (boatRows >= MAX_BOAT_ROWS)
		{
			return true;
		}
		boatRows++;
		return emit(RowTypes.BOAT, t, payload, PLAYER);
	}

	/**
	 * Where each written boat stands this client cycle, when it moved: [boat, x, y, plane, dx, dy], x and y the
	 * map tile under the centre of the boat's own scene and dx, dy the map direction of the boat's own +x. Both
	 * are read through transformToMainWorld, so a reader places any tile of the boat without knowing the
	 * client's pivot or which way its heading counts.
	 */
	private JsonArray boatPoses(WorldView top)
	{
		JsonArray poses = new JsonArray();
		for (WorldEntity entity : top.worldEntities())
		{
			WorldView own = entity == null ? null : entity.getWorldView();
			if (own == null || !boatScenes.containsKey(own.getId()))
			{
				continue;
			}
			int sizeX = Math.min(own.getSizeX(), Constants.SCENE_SIZE),
				sizeY = Math.min(own.getSizeY(), Constants.SCENE_SIZE);
			LocalPoint centre = new LocalPoint(sizeX * TILE / 2, sizeY * TILE / 2, own);
			LocalPoint main = entity.transformToMainWorld(centre);
			LocalPoint ahead = main == null ? null : entity.transformToMainWorld(centre.dx(TILE));
			if (ahead == null)
			{
				continue;
			}
			long x = Math.round((top.getBaseX() + main.getX() / (double) TILE) * 1000.0);
			long y = Math.round((top.getBaseY() + main.getY() / (double) TILE) * 1000.0);
			long dx = Math.round((ahead.getX() - main.getX()) * 1000.0 / TILE);
			long dy = Math.round((ahead.getY() - main.getY()) * 1000.0 / TILE);
			long[] now = {x, y, dx, dy, top.getPlane()};
			if (Arrays.equals(now, boatPoses.put(own.getId(), now)))
			{
				continue;
			}
			JsonArray pose = new JsonArray(6);
			pose.add("boat:" + own.getId());
			pose.add(x / 1000.0);
			pose.add(y / 1000.0);
			pose.add(top.getPlane());
			pose.add(dx / 1000.0);
			pose.add(dy / 1000.0);
			poses.add(pose);
		}
		return poses;
	}

	private String idOf(Actor actor)
	{
		String cached = actorIds.get(actor);
		if (cached != null)
		{
			return cached;
		}
		String id = actor instanceof NPC ? "npc:" + ((NPC) actor).getIndex()
			: "player:" + pseudonym(actor.getName()).toLowerCase(Locale.ROOT).replace(' ', '-');
		actorIds.put(actor, id);
		return id;
	}

	private String pseudonym(String name)
	{
		String key = name == null ? "" : Text.removeTags(name).toLowerCase(Locale.ROOT);
		return pseudonyms.computeIfAbsent(key, k -> "Adventurer " + (pseudonyms.size() + 1));
	}

	private boolean announce(String id, int npcId, int shownNpcId, double t)
	{
		if (leftIds.remove(id) && !lifecycle(id, "joined", t))
		{
			return false;
		}
		if (actors.contains(id))
		{
			return true;
		}
		boolean isNpc = npcId >= 0;
		if (isNpc ? npcActors >= MAX_NPC_ACTORS : playerActors >= MAX_PLAYER_ACTORS)
		{
			finish("actor limit");
			return false;
		}
		JsonObject payload = new JsonObject();
		if (npcId >= 0)
		{
			payload.addProperty("npc_id", npcId);
			if (shownNpcId != npcId)
			{
				payload.addProperty("shown_npc_id", shownNpcId);
			}
		}
		if (!emit(RowTypes.PRESENCE, t, payload, id))
		{
			return false;
		}
		actors.add(id);
		if (isNpc)
		{
			npcActors++;
		}
		else
		{
			playerActors++;
		}
		return true;
	}

	private void appearance(Player player, String id, double t)
	{
		PlayerComposition composition = player.getPlayerComposition();
		if (composition == null)
		{
			return;
		}
		int[] equipment = composition.getEquipmentIds();
		int[] colors = composition.getColors();
		int hash = 31 * Arrays.hashCode(equipment) + Arrays.hashCode(colors) + (composition.isFemale() ? 7 : 0)
			+ 13 * composition.getTransformedNpcId();
		Integer previous = appearance.get(id);
		if (previous != null && previous == hash)
		{
			return;
		}
		JsonObject payload = new JsonObject();
		payload.add("equipment_ids", ints(equipment));
		payload.add("colors", ints(colors));
		payload.addProperty("female", composition.isFemale());
		payload.addProperty("transformed_npc_id", composition.getTransformedNpcId());
		if (emit(RowTypes.APPEARANCE, t, payload, id))
		{
			appearance.put(id, hash);
		}
	}

	private static JsonArray ints(int[] values)
	{
		JsonArray list = new JsonArray();
		if (values != null)
		{
			for (int value : values)
			{
				list.add(value);
			}
		}
		return list;
	}

	private void pose(Actor actor, String id, WorldPoint at, double t, int npcId)
	{
		if (poseCount >= MAX_POSES)
		{
			finish("pose limit");
			return;
		}
		JsonObject payload = new JsonObject();
		payload.addProperty("plane", at.getPlane());
		JsonObject osrs = new JsonObject();
		osrs.addProperty("world_x", at.getX());
		osrs.addProperty("world_y", at.getY());
		if (npcId >= 0)
		{
			osrs.addProperty("npc_id", npcId);
		}
		osrs.addProperty("orientation", facing(actor));
		osrs.addProperty("animation", actor.getAnimation());
		osrs.addProperty("pose_animation", actor.getPoseAnimation());
		osrs.addProperty("animation_frame", actor.getAnimationFrame());
		osrs.addProperty("graphic", actor.getGraphic());
		osrs.addProperty("graphic_height", actor.getGraphicHeight());
		payload.add("osrs", osrs);
		if (emit(RowTypes.POSITION, t, payload, id))
		{
			poseCount++;
		}
	}

	// -1 while hidden
	private static int shownNpcId(NPC npc)
	{
		NPCComposition shown = npc.getTransformedComposition();
		return shown == null ? -1 : shown.getId();
	}

	private void npcVariant(NPC npc, String id, double t)
	{
		int shown = shownNpcId(npc);
		Integer before = shownNpc.put(id, shown);
		if (before == null || before == shown)
		{
			return;
		}
		JsonObject payload = new JsonObject();
		payload.addProperty("npc_id", npc.getId());
		payload.addProperty("shown_npc_id", shown);
		emit("osrs.npc_variant", t, payload, id);
	}

	/** osrs.poses entry: [id, x, y, plane, orientation, animation, pose animation, frame, graphic,
	 * npc id, graphic height, client slot]. */
	private void crowdPose(JsonArray crowd, Actor actor, String id, WorldPoint at, int npcId)
	{
		JsonArray entry = new JsonArray(12);
		entry.add(id);
		entry.add(at.getX());
		entry.add(at.getY());
		entry.add(at.getPlane());
		entry.add(facing(actor));
		entry.add(actor.getAnimation());
		entry.add(actor.getPoseAnimation());
		entry.add(actor.getAnimationFrame());
		entry.add(actor.getGraphic());
		entry.add(npcId);
		entry.add(actor.getGraphicHeight());
		// The client slot preserves draw ordering for actors sharing a tile.
		entry.add(
			actor instanceof Player ? ((Player) actor).getId() : actor instanceof NPC ? ((NPC) actor).getIndex() : -1);
		crowd.add(entry);
	}

	/** One object found on a tile, with what identifies it across scene loads. */
	private static final class Found
	{
		final TileObject object;
		final int impostor;
		final long signature;

		Found(TileObject object, int kind, int config, int impostor)
		{
			this.object = object;
			this.impostor = impostor;
			this.signature = signature(object.getId(), impostor, kind, config);
		}
	}

	static long signature(int id, int kind, int config)
	{
		return signature(id, STATIC_OBJECT, kind, config);
	}

	static int id(long signature)
	{
		return (int) ((signature >>> 33) & 0xFFFFFF);
	}

	static int kind(long signature)
	{
		return (int) ((signature >>> 7) & 3);
	}

	static int type(long signature)
	{
		return (int) ((signature >>> 2) & 31);
	}

	static int orientation(long signature)
	{
		return (int) (signature & 3);
	}

	private static long signature(int id, int impostor, int kind, int config)
	{
		return ((long) (id & 0xFFFFFF) << 33) | impostorBits(impostor)
			| ((long) kind << 7) | ((long) (config & 31) << 2) | (config >>> 6 & 3);
	}

	private static long impostorBits(int impostor)
	{
		return (long) ((Math.max(-1, impostor) + 1) & 0xFFFFFF) << 9;
	}

	/** The signature without its impostor, which follows game state rather than the object. */
	private static long base(long signature)
	{
		return signature & ~(0xFFFFFFL << 9);
	}

	/**
	 * Every object and ground item in the loaded scene, all planes, in this tick. A tile already written
	 * this scene is compared and only its differences are written.
	 */
	private void baselineScene(WorldView view, double t)
	{
		changingObjects.clear();
		int written = 0;
		Scene scene = view.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		if (tiles == null)
		{
			return;
		}
		int baseX = view.getBaseX(), baseY = view.getBaseY();
		byte[][][] settings = view.getTileSettings();
		// An instance is put together from pieces of the map, so it is written in full.
		Known known = mapped || squares == null || view.isInstance() ? null : new Known(baseX, baseY);
		mapped = true;
		JsonArray objects = new JsonArray();
		JsonArray gone = new JsonArray();
		JsonArray replaced = new JsonArray();
		JsonArray items = new JsonArray();
		List<Found> here = new ArrayList<>();
		for (int plane = 0; plane < Constants.MAX_Z; plane++)
		{
			for (int sx = 0; sx < GroundRows.SIZE; sx++)
			{
				for (int sy = 0; sy < GroundRows.SIZE; sy++)
				{
					Tile tile = GroundRows.at(tiles, plane, sx, sy);
					// Bridges shift the upper three floors into slots 0..2. The displaced
					// ground is linked from the deck and only sometimes also in slot 3.
					if (plane == 3 && GroundRows.bridge(settings, sx, sy))
					{
						Tile below = GroundRows.physical(tiles, settings, 0, sx, sy);
						if (below != null)
						{
							tile = below;
						}
					}
					int worldX = baseX + sx, worldY = baseY + sy;
					long tileKey = key(worldX, plane, worldY);
					long[] before = sceneObjects.get(tileKey);
					if (tile == null && before == null)
					{
						continue;
					}
					here.clear();
					if (tile != null)
					{
						anchoredObjects(tile, sx, sy, here);
						items(tile, worldX, worldY, plane, items);
					}
					long[] now = new long[here.size()];
					for (int i = 0; i < now.length; i++)
					{
						now[i] = here.get(i).signature;
					}
					Arrays.sort(now);
					boolean same = before == null ? now.length == 0 : Arrays.equals(before, now);
					if (!same && written + now.length > MAX_SCENE_OBJECTS)
					{
						continue;
					}
					for (Found found : here)
					{
						watchObject(found, worldX, worldY, plane);
					}
					if (same)
					{
						continue;
					}
					if (before != null)
					{
						for (long old : before)
						{
							if (Arrays.binarySearch(now, old) < 0)
							{
								gone.add(entry(base(old), worldX, worldY, plane));
							}
						}
					}
					for (Found found : here)
					{
						if (before != null && Arrays.binarySearch(before, found.signature) >= 0)
						{
							continue;
						}
						if (known != null && known.has(tileKey, found.signature))
						{
							written++;
							continue;
						}
						// A changed look on a previously seen tile starts now, not at the scene's start.
						JsonArray target = containsBase(before, found.signature) ? replaced : objects;
						target.add(entry(found.signature, worldX, worldY, plane));
						written++;
					}
					if (now.length == 0)
					{
						sceneObjects.remove(tileKey);
					}
					else
					{
						sceneObjects.put(tileKey, now);
					}
				}
			}
		}
		for (JsonObject ground : GroundRows.of(view, GroundRows.SIZE, GroundRows.SIZE))
		{
			if (!emit(RowTypes.GROUND, t, ground, PLAYER))
			{
				return;
			}
		}
		// Removals first: an object whose look changed is written as gone and then as it stands now.
		if (!emitObjects("despawned", gone, t) || !emitObjects("spawned", replaced, t)
			|| (known != null && !known.write(t)) || !emitObjects("baseline", objects, t))
		{
			return;
		}
		emitItems(view, items, t);
	}

	/** What the viewer can fill in from its own game files, less what is not there right now. */
	private final class Known
	{
		private final int baseX, baseY;
		private final List<Integer> ids = new ArrayList<>();
		private final List<MapSquares.Placed> all;
		private final Map<Long, List<Integer>> byTile = new HashMap<>();
		private final BitSet here = new BitSet();

		Known(int baseX, int baseY)
		{
			this.baseX = baseX;
			this.baseY = baseY;
			for (int id : MapSquares.under(baseX, baseY))
			{
				if (squares.hash(id) != null)
				{
					ids.add(id);
				}
			}
			all = squares.scenery(ids, baseX, baseY);
			for (int i = 0; i < all.size(); i++)
			{
				MapSquares.Placed object = all.get(i);
				byTile.computeIfAbsent(key(object.x, object.plane, object.y), ignored -> new ArrayList<>(2)).add(i);
			}
		}

		boolean has(long tileKey, long signature)
		{
			for (int i : byTile.getOrDefault(tileKey, List.of()))
			{
				if (all.get(i).signature == signature && !here.get(i))
				{
					here.set(i);
					return true;
				}
			}
			return false;
		}

		boolean write(double t)
		{
			if (here.isEmpty())
			{
				return true;
			}
			JsonObject payload = new JsonObject();
			payload.addProperty("base_x", baseX);
			payload.addProperty("base_y", baseY);
			JsonArray from = new JsonArray(), without = new JsonArray();
			for (int id : ids)
			{
				from.add(id);
				from.add(squares.hash(id));
			}
			// Each as the step from the one before.
			int last = 0;
			for (int i = here.nextClearBit(0); i < all.size(); i = here.nextClearBit(i + 1))
			{
				without.add(i - last);
				last = i;
			}
			payload.add("squares", from);
			payload.add("without", without);
			log.debug("Friend Cam leaves {} objects to the map, which has {}", here.cardinality(), all.size());
			return emit(RowTypes.MAP, t, payload, PLAYER);
		}
	}

	/** A tile's objects; a game object is listed only on the tile it is anchored on. */
	private void anchoredObjects(Tile tile, int sx, int sy, List<Found> here)
	{
		GameObject[] gameObjects = tile.getGameObjects();
		if (gameObjects != null)
		{
			for (GameObject object : gameObjects)
			{
				if (object == null)
				{
					continue;
				}
				Point min = object.getSceneMinLocation();
				if (min != null && (min.getX() != sx || min.getY() != sy))
				{
					continue;
				}
				here.add(new Found(object, KIND_GAME, object.getConfig(), impostor(object.getId())));
			}
		}
		WallObject wall = tile.getWallObject();
		if (wall != null)
		{
			here.add(new Found(wall, KIND_WALL, wall.getConfig(), impostor(wall.getId())));
		}
		GroundObject ground = tile.getGroundObject();
		if (ground != null)
		{
			here.add(new Found(ground, KIND_GROUND, ground.getConfig(), impostor(ground.getId())));
		}
		DecorativeObject decoration = tile.getDecorativeObject();
		if (decoration != null)
		{
			here.add(new Found(decoration, KIND_DECORATIVE, decoration.getConfig(), impostor(decoration.getId())));
		}
	}

	private static void items(Tile tile, int worldX, int worldY, int plane, JsonArray items)
	{
		List<TileItem> ground = tile.getGroundItems();
		if (ground == null)
		{
			return;
		}
		for (TileItem item : ground)
		{
			if (item == null || items.size() >= MAX_SCENE_ITEMS)
			{
				continue;
			}
			items.add(itemEntry(worldX, worldY, plane, item.getId(), item.getQuantity()));
		}
	}

	/** [x, y, plane, item id, quantity]. */
	private static JsonArray itemEntry(int worldX, int worldY, int plane, int id, int quantity)
	{
		JsonArray entry = new JsonArray();
		entry.add(worldX);
		entry.add(worldY);
		entry.add(plane);
		entry.add(id);
		entry.add(quantity);
		return entry;
	}

	/** The scene's ground items; the first row's box replaces what an earlier load held there. */
	private void emitItems(WorldView view, JsonArray items, double t)
	{
		int from = 0;
		do
		{
			JsonArray chunk = chunk(items, from);
			JsonObject payload = new JsonObject();
			payload.addProperty("scope", from == 0 ? "scene" : "baseline");
			if (from == 0)
			{
				payload.addProperty("base_x", view.getBaseX());
				payload.addProperty("base_y", view.getBaseY());
				payload.addProperty("size", Constants.SCENE_SIZE);
			}
			payload.add("items", chunk);
			if (!emit("osrs.ground_items", t, payload, PLAYER))
			{
				return;
			}
			from += OBJECT_CHUNK;
		}
		while (from < items.size());
	}

	public void itemChanged(Tile tile, TileItem item, int quantity, boolean spawned)
	{
		if (!opened() || tile == null || item == null)
		{
			return;
		}
		WorldPoint at = tile.getWorldLocation();
		if (at == null)
		{
			return;
		}
		double t = clock.time();
		if (objectEvents >= MAX_OBJECT_EVENTS)
		{
			finish("object event limit");
			return;
		}
		JsonObject payload = new JsonObject();
		payload.addProperty("scope", spawned ? "spawned" : "despawned");
		JsonArray items = new JsonArray();
		items.add(itemEntry(at.getX(), at.getY(), at.getPlane(), item.getId(), quantity));
		payload.add("items", items);
		if (emit("osrs.ground_items", t, payload, PLAYER))
		{
			objectEvents++;
		}
	}

	/** A game object's anchor is its own tile. Removal uses the original identity, without the impostor. */
	private static JsonObject entry(long signature, int worldX, int worldY, int plane)
	{
		JsonObject entry = new JsonObject();
		entry.addProperty("x", worldX);
		entry.addProperty("y", worldY);
		entry.addProperty("plane", plane);
		entry.addProperty("id", id(signature));
		entry.addProperty("kind", kind(signature));
		entry.addProperty("type", type(signature));
		entry.addProperty("orientation", orientation(signature));
		int impostor = (int) ((signature >>> 9) & 0xFFFFFF) - 1;
		if (impostor >= 0)
		{
			entry.addProperty("impostor_id", impostor);
		}
		return entry;
	}

	// -1 is a changing object with no visible form right now. It must stay under observation.
	private static final int STATIC_OBJECT = -2;

	private int impostor(int objectId)
	{
		try
		{
			ObjectComposition definition = client.getObjectDefinition(objectId);
			if (definition == null || definition.getImpostorIds() == null)
			{
				return STATIC_OBJECT;
			}
			ObjectComposition impostor = definition.getImpostor();
			return impostor == null ? -1 : impostor.getId();
		}
		catch (RuntimeException e)
		{
			return STATIC_OBJECT;
		}
	}

	private static final class ChangingObject
	{
		final Set<WorldPoint> tiles = new LinkedHashSet<>();
		int shown;
	}

	private void watchObject(Found found, int x, int y, int plane)
	{
		if (found.impostor == STATIC_OBJECT)
		{
			return;
		}
		ChangingObject group = changingObjects.computeIfAbsent(found.object.getId(), ignored -> new ChangingObject());
		// A second copy can spawn after a change, before the other copies have been sampled.
		group.shown = group.tiles.isEmpty() || group.shown == found.impostor ? found.impostor : STATIC_OBJECT;
		group.tiles.add(new WorldPoint(x, y, plane));
	}

	private void forgetObject(int id, int x, int y, int plane)
	{
		ChangingObject group = changingObjects.get(id);
		if (group == null)
		{
			return;
		}
		long[] remaining = sceneObjects.get(key(x, plane, y));
		if (remaining != null)
		{
			for (long value : remaining)
			{
				if (value >>> 33 == id)
				{
					return;
				}
			}
		}
		group.tiles.remove(new WorldPoint(x, y, plane));
		if (group.tiles.isEmpty())
		{
			changingObjects.remove(id);
		}
	}

	/** A transform changes the visible model without spawning a new TileObject. Keep its original identity. */
	private void changedImpostors(double t)
	{
		if (changingObjects.isEmpty())
		{
			return;
		}
		JsonArray gone = new JsonArray(), shown = new JsonArray();
		for (Map.Entry<Integer, ChangingObject> group : changingObjects.entrySet())
		{
			int id = group.getKey(), look = impostor(id);
			ChangingObject object = group.getValue();
			if (look == STATIC_OBJECT || look == object.shown)
			{
				continue;
			}
			object.shown = look;
			for (WorldPoint tile : object.tiles)
			{
				int x = tile.getX(), y = tile.getY(), plane = tile.getPlane();
				long[] held = sceneObjects.get(key(x, plane, y));
				if (held == null)
				{
					continue;
				}
				boolean changed = false;
				for (int i = 0; i < held.length; i++)
				{
					long old = held[i];
					if (old >>> 33 != id)
					{
						continue;
					}
					long next = base(old) | impostorBits(look);
					if (next == old)
					{
						continue;
					}
					if (objectEvents + 2 > MAX_OBJECT_EVENTS)
					{
						finish("object event limit");
						return;
					}
					objectEvents += 2;
					gone.add(entry(base(old), x, y, plane));
					shown.add(entry(next, x, y, plane));
					held[i] = next;
					changed = true;
				}
				if (changed)
				{
					Arrays.sort(held);
				}
			}
		}
		if (emitObjects("despawned", gone, t))
		{
			emitObjects("spawned", shown, t);
		}
	}

	private boolean emitObjects(String scope, JsonArray objects, double t)
	{
		for (int from = 0; from < objects.size(); from += OBJECT_CHUNK)
		{
			JsonArray chunk = chunk(objects, from);
			JsonObject payload = new JsonObject();
			payload.addProperty("scope", scope);
			payload.add("objects", chunk);
			if (!emit(RowTypes.OBJECT, t, payload, PLAYER))
			{
				return false;
			}
		}
		return true;
	}

	private static JsonArray chunk(JsonArray all, int from)
	{
		JsonArray chunk = new JsonArray();
		for (int i = from; i < Math.min(all.size(), from + OBJECT_CHUNK); i++)
		{
			chunk.add(all.get(i));
		}
		return chunk;
	}

	/** The deck and its displaced ground can both report plane 0. Only the linked tile is underneath. */
	private static int objectPlane(WorldView view, Tile tile, WorldPoint at)
	{
		if (at.getPlane() != 0)
		{
			return at.getPlane();
		}
		int x = at.getX() - view.getBaseX(), y = at.getY() - view.getBaseY();
		byte[][][] settings = view.getTileSettings();
		if (!GroundRows.bridge(settings, x, y))
		{
			return 0;
		}
		Scene scene = view.getScene();
		Tile[][][] tiles = scene == null ? null : scene.getTiles();
		return tiles != null && GroundRows.physical(tiles, settings, 0, x, y) == tile ? 3 : 0;
	}

	public void objectChanged(Tile tile, TileObject object, boolean spawned)
	{
		if (!opened() || tile == null || object == null)
		{
			return;
		}
		double t = clock.time();
		if (checkLimit(t))
		{
			return;
		}
		Player me = client.getLocalPlayer();
		WorldView view = client.getTopLevelWorldView();
		seeBoats(view);
		if (boats)
		{
			// An object on deck sits in the boat's own tiles, far off the map: the boat's scene is written again.
			WorldView own = object.getWorldView();
			if (own != null && own != view && !own.isTopLevel())
			{
				boatsChanged.add(own.getId());
				return;
			}
		}
		WorldPoint at = tile.getWorldLocation();
		if (me == null || view == null || at == null || me.getWorldLocation() == null)
		{
			return;
		}
		int kind = object instanceof WallObject ? KIND_WALL
			: object instanceof GroundObject ? KIND_GROUND
				: object instanceof DecorativeObject ? KIND_DECORATIVE : KIND_GAME;
		int config = object instanceof GameObject ? ((GameObject) object).getConfig()
			: object instanceof WallObject ? ((WallObject) object).getConfig()
				: object instanceof GroundObject ? ((GroundObject) object).getConfig()
					: object instanceof DecorativeObject ? ((DecorativeObject) object).getConfig() : 0;
		int anchorX = at.getX(), anchorY = at.getY();
		if (object instanceof GameObject && ((GameObject) object).getSceneMinLocation() != null)
		{
			anchorX = view.getBaseX() + ((GameObject) object).getSceneMinLocation().getX();
			anchorY = view.getBaseY() + ((GameObject) object).getSceneMinLocation().getY();
		}
		Found found = new Found(object, kind, config, impostor(object.getId()));
		int plane = objectPlane(view, tile, at);
		long tileKey = key(anchorX, plane, anchorY);
		if (transition(tileKey, found.signature, spawned))
		{
			if (spawned)
			{
				watchObject(found, anchorX, anchorY, plane);
			}
			else
			{
				forgetObject(object.getId(), anchorX, anchorY, plane);
			}
			if (objectEvents >= MAX_OBJECT_EVENTS)
			{
				finish("object event limit");
				return;
			}
			JsonObject payload = new JsonObject();
			payload.addProperty("scope", spawned ? "spawned" : "despawned");
			JsonArray objects = new JsonArray();
			objects.add(entry(found.signature, anchorX, anchorY, plane));
			payload.add("objects", objects);
			if (emit(RowTypes.OBJECT, t, payload, PLAYER))
			{
				objectEvents++;
			}
		}
	}

	private static boolean containsBase(long[] held, long signature)
	{
		if (held == null)
		{
			return false;
		}
		for (long value : held)
		{
			if (base(value) == base(signature))
			{
				return true;
			}
		}
		return false;
	}

	/** Update a tile's written objects; false when the change is already written (or a despawn of nothing written). */
	private boolean transition(long tileKey, long signature, boolean spawned)
	{
		long[] held = sceneObjects.get(tileKey);
		if (spawned)
		{
			if (containsBase(held, signature))
			{
				return false;
			}
			long[] next = held == null ? new long[]{signature} : Arrays.copyOf(held, held.length + 1);
			next[next.length - 1] = signature;
			Arrays.sort(next);
			sceneObjects.put(tileKey, next);
			return true;
		}
		if (held == null)
		{
			return false;
		}
		for (int i = 0; i < held.length; i++)
		{
			if (base(held[i]) != base(signature))
			{
				continue;
			}
			long[] next = new long[held.length - 1];
			System.arraycopy(held, 0, next, 0, i);
			System.arraycopy(held, i + 1, next, i, held.length - i - 1);
			if (next.length == 0)
			{
				sceneObjects.remove(tileKey);
			}
			else
			{
				sceneObjects.put(tileKey, next);
			}
			return true;
		}
		return false;
	}

	private boolean checkLimit(double t)
	{
		String limit = t >= maxSeconds ? "time limit"
			: poseCount >= MAX_POSES ? "pose limit" : "";
		if (!limit.isEmpty())
		{
			finish(limit);
			return true;
		}
		return false;
	}

	public boolean exhausted()
	{
		return !running && sealedAt >= 0;
	}

	/** Ends the take with a closing row, unless its first scene was never written. */
	public void finish(String why)
	{
		if (!running)
		{
			return;
		}
		running = false;
		sealedAt = armed ? 0 : clock.time();
		if (!armed)
		{
			emit("friendcam.end", sealedAt, new JsonObject(), PLAYER, true);
		}
		armed = false;
		log.debug("Take ended: {}", why);
	}
}
