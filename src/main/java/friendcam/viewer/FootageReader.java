// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.viewer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import friendcam.capture.GroundRows;
import friendcam.capture.MapSquares;
import friendcam.capture.Movement;
import friendcam.capture.TakeClock;
import friendcam.capture.RowTypes;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static friendcam.viewer.Footage.*;

final class FootageReader
{
	static final long MAX_GROUND_VALUES = 40_000_000;
	static final int MAX_SCENE_OBJECTS = 100_000, MAX_OBJECTS = 2_000_000;
	/** A scene is at most three map squares wide. */
	private static final int MAX_SQUARES = 9;
	/** Items on the ground at once. Each one searches them all. */
	private static final int MAX_DROPS = 2048;
	private int itemChanges, samples, objects, actors, appearances;
	private long groundValues;
	private int shots, graphics, notes;
	private final Movement movement = new Movement();
	private final Map<String, Boat> loaded = new HashMap<>();
	private final Set<Actor> crowd = new HashSet<>();
	private int boatRows, boatCorners, boatSamples;
	private long boatCells;
	// Keeps growing while it is watched.
	private Footage live;
	private Scene liveScene;
	private double liveTime;
	private final Set<List<Scenery>> touched = Collections.newSetFromMap(new IdentityHashMap<>());
	private final MapSquares squares;

	FootageReader(MapSquares squares)
	{
		this.squares = squares;
	}

	/** Whether the game files here have the scenery a row leaves out: null while the game may still be fetching them. */
	static Boolean has(MapSquares squares, JsonObject payload)
	{
		JsonArray from = array(payload, "squares");
		boolean missing = false;
		for (int i = 0; i + 1 < from.size() && i < MAX_SQUARES * 2; i += 2)
		{
			Integer hash = squares.hash(from.get(i).getAsInt());
			missing |= hash == null;
			if (hash != null && hash != from.get(i + 1).getAsInt())
			{
				return false;
			}
		}
		return missing ? null : Boolean.TRUE;
	}

	/**
	 * Adds the next rows and indexes only what they changed. The caller must own the
	 * footage: nothing may be drawing from it on another thread. Returns null until the header has arrived.
	 */
	Footage append(List<JsonObject> rows) throws IOException
	{
		try
		{
			for (JsonObject row : rows)
			{
				String type = str(row, "type", "");
				if (live == null)
				{
					Footage opened = new Footage();
					liveScene = header(opened, row, type);
					live = opened;
					continue;
				}
				if (++live.rows > 250_000)
				{
					throw new IOException("There is too much picture data.");
				}
				double t = number(row, "elapsed_s", liveTime);
				if (t < liveTime || t > 10800)
				{
					throw new IOException("The picture data is out of order.");
				}
				liveTime = live.duration = t;
				if ("friendcam.time".equals(type))
				{
					live.pace = number(row, "next_s", LiveClock.LEAST);
				}
				JsonObject p = obj(row, "payload");
				if (RowTypes.SCENE.equals(type))
				{
					if (live.scenes.size() >= 128)
					{
						throw new IOException("Too many scene changes.");
					}
					liveScene = new Scene(t, str(p, "dimension", liveScene.dimension));
					loaded.clear();
					crowd.clear();
					live.scenes.add(liveScene);
				}
				else
				{
					parse(live, liveScene, type, str(row, "user_id", "player"), t, p);
				}
			}
		}
		catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException e)
		{
			// The message can quote the data, and this one is shown in the chat box, where tags are not just text.
			throw new IOException("Invalid picture data.", e);
		}
		if (live == null)
		{
			return null;
		}
		for (Scene scene : live.scenes)
		{
			scene.effects.append();
			for (List<Boat> track : scene.boats.values())
			{
				for (Boat boat : track)
				{
					boat.finish();
				}
			}
			boolean added = false;
			for (List<Scenery> track : scene.objects.values())
			{
				if (touched.contains(track))
				{
					added |= index(scene, track);
				}
			}
			if (added)
			{
				scene.sortNearby();
			}
		}
		touched.clear();
		return live;
	}

	/** Orders one object's history and files it by block. True when it was not filed before. */
	private static boolean index(Scene scene, List<Scenery> track)
	{
		track.sort(Comparator.comparingDouble(Scenery::time));
		Scenery previous = null;
		for (Scenery object : track)
		{
			if (previous != null && previous.present && object.present && previous.id == object.id)
			{
				object.animationStart = previous.animationStart;
			}
			previous = object;
		}
		if (!scene.filed.add(track))
		{
			return false;
		}
		Scenery first = track.get(0);
		// At a bridge the client shifts the deck down to plane 0 and keeps the
		// displaced ground in slot 3. Its scenery (e.g. Exchange paving) is visible below the deck.
		int displayPlane = first.plane == 3 && scene.terrain.isBridge(first.x, first.y) ? 0 : first.plane;
		long block = Scene.block(first.x >> 3, first.y >> 3, displayPlane);
		scene.nearby.computeIfAbsent(block, key -> new ArrayList<>()).add(track);
		return true;
	}

	/** The first row; returns the footage's first scene. */
	private Scene header(Footage footage, JsonObject row, String type) throws IOException
	{
		if (!RowTypes.HEADER.equals(type) || !TakeClock.GAME.equals(str(row, "game", ""))
			|| !TakeClock.FORMAT.equals(str(row, "format", "")))
		{
			throw new IOException("You and your friend have different versions of Friend Cam. Update both.");
		}
		footage.revision = integer(obj(row, "osrs"), "cache_revision", 0);
		Scene scene = new Scene(0, str(obj(row, "spatial"), "dimension", "osrs:surface"));
		footage.scenes.add(scene);
		return scene;
	}

	// Disjoint lifetimes per slot allow a binary search at any moment.
	private void drops(List<List<Drop>> slots, JsonObject p, double time)
	{
		String scope = str(p, "scope", "");
		boolean remove = scope.equals("despawned");
		if (scope.equals("scene"))
		{
			int x = integer(p, "base_x", -1), y = integer(p, "base_y", -1), size = integer(p, "size", 0);
			if (x < 0 || y < 0 || size <= 0 || size > 256)
			{
				return;
			}
			for (List<Drop> track : slots)
			{
				Drop d = track.get(track.size() - 1);
				if (d.end > time && d.x >= x && d.x - x < size && d.y >= y && d.y - y < size)
				{
					d.end = time;
				}
			}
		}
		else if (!remove && !scope.equals("baseline") && !scope.equals("spawned"))
		{
			return;
		}
		for (JsonElement e : array(p, "items"))
		{
			if (itemChanges++ >= 50_000)
			{
				return;
			}
			if (!e.isJsonArray() || e.getAsJsonArray().size() != 5)
			{
				continue;
			}
			JsonArray a = e.getAsJsonArray();
			int x = WorldEffects.integer(a.get(0), 65535), y = WorldEffects.integer(a.get(1), 65535);
			int plane = WorldEffects.integer(a.get(2), 3), id = WorldEffects.integer(a.get(3), 65535);
			int quantity = WorldEffects.integer(a.get(4), Integer.MAX_VALUE);
			if (x < 0 || y < 0 || plane < 0 || id < 0 || quantity <= 0)
			{
				continue;
			}
			List<Drop> free = null;
			for (List<Drop> track : slots)
			{
				Drop d = track.get(track.size() - 1);
				if (!remove && d.end <= time)
				{
					free = track;
					break;
				}
				if (remove && d.end > time && d.x == x && d.y == y && d.plane == plane && d.id == id
					&& d.quantity == quantity)
				{
					d.end = time;
					break;
				}
			}
			if (remove)
			{
				continue;
			}
			if (free == null)
			{
				if (slots.size() >= MAX_DROPS)
				{
					continue;
				}
				slots.add(free = new ArrayList<>());
			}
			free.add(new Drop(time, x, y, plane, id, quantity));
		}
	}

	private void parse(Footage r, Scene s, String type, String user, double t, JsonObject p) throws IOException
	{
		switch (type)
		{
			case RowTypes.HEADS:
				for (JsonElement e : array(p, "heads"))
				{
					JsonArray a = e.getAsJsonArray();
					if (a.size() != 7)
					{
						throw new IllegalArgumentException("Invalid head");
					}
					int[] head = new int[6];
					for (int i = 0; i < 6; i++)
					{
						head[i] = (int) num(a, i + 1);
					}
					if (room())
					{
						actor(s, a.get(0).getAsString()).heads.add(new State(t, head));
					}
				}
				break;
			case RowTypes.HIT:
				if (room())
				{
					actor(s, str(p, "on", user)).hits.add(new Hit(t, t + Math.max(0, Math.min(3, number(p, "for", 0))),
						integer(p, "type", -1), integer(p, "amount", 0)));
				}
				break;
			case RowTypes.VIEW:
				state(r.views, t, p, 3);
				break;
			case RowTypes.STATS:
				state(r.stats, t, p, 6);
				break;
			case RowTypes.INVENTORY:
				state(r.inventory, t, p, 56);
				break;
			case RowTypes.EQUIPMENT:
				state(r.equipment, t, p, 28);
				break;
			case "osrs.ground_items":
				drops(s.drops, p, t);
				break;
			case RowTypes.REGION:
				s.terrain.instance = bool(p, "instance");
				break;
			case RowTypes.GROUND:
				if ((groundValues += (long) array(p, "tiles").size() * GroundRows.SIZE) <= MAX_GROUND_VALUES)
				{
					GroundRows.read(p, s.terrain);
				}
				break;
			case RowTypes.PRESENCE:
				Actor entered = actor(s, user);
				entered.npcId = integer(p, "npc_id", -1);
				if (present(p, "shown_npc_id"))
				{
					entered.variants.add(new Variant(t, integer(p, "shown_npc_id", -1)));
				}
				break;
			case "osrs.npc_variant":
				if (present(p, "shown_npc_id"))
				{
					actor(s, user).variants.add(new Variant(t, integer(p, "shown_npc_id", -1)));
				}
				break;
			case RowTypes.LIFECYCLE:
				actor(s, str(p, "actor_id", user)).presence.add(new Presence(t, !"left".equals(str(p, "state", ""))));
				break;
			case RowTypes.APPEARANCE:
				if (++appearances > 40_000)
				{
					throw new IOException("Too many appearance changes.");
				}
				r.appearances.computeIfAbsent(user, ignored -> new ArrayList<>()).add(new Appearance(t,
					ints(array(p, "equipment_ids"), 12), ints(array(p, "colors"), 5), bool(p, "female"),
					integer(p, "transformed_npc_id", -1)));
				break;
			case RowTypes.POSITION:
				position(s, user, t, p);
				break;
			case RowTypes.POSES:
				Set<Actor> here = new HashSet<>();
				for (JsonElement e : array(p, "poses"))
				{
					JsonArray a = e.getAsJsonArray();
					if (a.size() < 12)
					{
						throw new IllegalArgumentException("Short pose");
					}
					Actor target = actor(s, a.get(0).getAsString());
					if (!target.id.equals("player") && here.add(target) && !crowd.contains(target))
					{
						target.presence.add(new Presence(t, true));
					}
					Sample sample = new Sample(t, num(a, 1) + .5, num(a, 2) + .5, plane((int) num(a, 3)),
						(int) num(a, 4), (int) num(a, 5), (int) num(a, 7), (int) num(a, 6), (int) num(a, 9));
					sample.slot = (int) num(a, 11);
					graphic(target, sample, (int) num(a, 8), (int) num(a, 10));
					add(target, target.poses, sample);
				}
				// The crowd batch is a snapshot. A departed actor must not cover its replacement.
				for (Actor previous : crowd)
				{
					if (!here.contains(previous))
					{
						previous.presence.add(new Presence(t, false));
					}
				}
				crowd.clear();
				crowd.addAll(here);
				break;
			case "osrs.projectile":
				if (shots < 20_000 && s.effects.projectile(t, p))
				{
					shots++;
				}
				break;
			case "osrs.graphics":
				graphics += s.effects.graphics(t, p, 10_000 - graphics);
				break;
			case RowTypes.BOAT:
				boat(s, t, p);
				break;
			case RowTypes.MOTION:
				for (JsonElement e : array(p, "ids"))
				{
					movement.name(e.getAsString());
				}
				for (JsonElement e : array(p, "samples"))
				{
					motion(s, t, e.getAsJsonArray());
				}
				for (JsonElement e : array(p, "boats"))
				{
					boatPose(t, e.getAsJsonArray());
				}
				break;
			case RowTypes.MAP:
				// The viewer has asked for all of it by now.
				if (Boolean.TRUE.equals(has(squares, p)))
				{
					scenery(s, p);
				}
				break;
			case RowTypes.OBJECT:
				String scope = str(p, "scope", "baseline");
				for (JsonElement e : array(p, "objects"))
				{
					object(s, t, scope, e.getAsJsonObject());
				}
				break;
			default:
				break;
		}
	}

	private boolean room()
	{
		return notes++ < 200_000;
	}

	private void state(List<State> track, double t, JsonObject p, int size)
	{
		int[] at = ints(array(p, "at"), size);
		if (at.length != 0 && at.length != size)
		{
			throw new IllegalArgumentException("Invalid numbers");
		}
		// An empty camera means nothing.
		if (room() && (at.length > 0 || size != 3))
		{
			track.add(new State(t, at));
		}
	}

	private void boat(Scene scene, double t, JsonObject row) throws IOException
	{
		String id = str(row, "boat", "");
		if (id.isEmpty() || id.length() > 64 || ++boatRows > 20_000)
		{
			throw new IOException("Invalid boat identifier or too many boat rows.");
		}
		if (t < .05)
		{
			t = scene.start;
		}
		Boat boat = loaded.get(id);
		switch (str(row, "scope", ""))
		{
			case "gone":
				if (boat != null)
				{
					boat.until = t;
					loaded.remove(id);
				}
				break;
			case "scene":
				int width = integer(row, "size_x", 0), length = integer(row, "size_y", 0);
				if (width < 1 || width > GroundRows.SIZE || length < 1 || length > GroundRows.SIZE)
				{
					throw new IOException("Invalid boat dimensions.");
				}
				if (boat == null || width != boat.width || length != boat.length)
				{
					if (boat != null)
					{
						boat.until = t;
					}
					if ((boat == null && loaded.size() >= 64)
						|| (boatCorners += (width + 1) * (length + 1) * 4) > 2_000_000)
					{
						throw new IOException("Too many boat scenes.");
					}
					boat = new Boat(t, width, length);
					loaded.put(id, boat);
					scene.boats.computeIfAbsent(id, ignored -> new ArrayList<>()).add(boat);
				}
				boatLook(boat, t, array(row, "objects"));
				break;
			case "ground":
				if (boat != null)
				{
					if ((boatCells += array(row, "tiles").size() * (long) boat.length) > 500_000)
					{
						throw new IOException("Too many boat tiles.");
					}
					GroundRows.readDeck(row, boat, boat.width, boat.length);
				}
				break;
			default:
				break;
		}
	}

	private void boatLook(Boat boat, double t, JsonArray entries) throws IOException
	{
		if (entries.size() > 1024 || (objects += entries.size()) > MAX_OBJECTS)
		{
			throw new IOException("Too many deck objects.");
		}
		Map<String, Scenery> previous = new HashMap<>();
		if (!boat.looks.isEmpty())
		{
			for (Scenery object : boat.looks.get(boat.looks.size() - 1).objects)
			{
				previous.put(object.key(), object);
			}
		}
		Boat.Look look = new Boat.Look(t);
		for (JsonElement entry : entries)
		{
			JsonObject j = entry.getAsJsonObject();
			Scenery object = scenery(j, t, true);
			if (object.id < 0 || object.x < 0 || object.x >= boat.width || object.y < 0 || object.y >= boat.length)
			{
				continue;
			}
			Scenery old = previous.get(object.key());
			// Firing one cannon must not restart every other animation on deck.
			look.add(old != null && old.animation == object.animation ? old : object);
		}
		boat.looks.add(look);
	}

	private void boatPose(double t, JsonArray a) throws IOException
	{
		if (a.size() < 6)
		{
			return;
		}
		Boat boat = loaded.get(a.get(0).getAsString());
		if (boat == null)
		{
			return;
		}
		double x = num(a, 1), y = num(a, 2), dx = num(a, 4), dy = num(a, 5);
		if (Math.abs(x) > 100_000 || Math.abs(y) > 100_000 || Math.hypot(dx, dy) < .5)
		{
			return;
		}
		if (++boatSamples > 1_000_000)
		{
			throw new IOException("Too many boat motion samples.");
		}
		boat.poses.add(new Boat.Pose(t, x, y, plane((int) num(a, 3)), Math.atan2(dy, dx)));
	}

	private void position(Scene s, String user, double t, JsonObject p) throws IOException
	{
		JsonObject o = obj(p, "osrs");
		if (!o.has("world_x") || !o.has("world_y"))
		{
			return;
		}
		Actor actor = actor(s, user);
		Sample sample = new Sample(t, number(o, "world_x", 0) + .5, number(o, "world_y", 0) + .5,
			plane(integer(p, "plane", 0)), integer(o, "orientation", 0), integer(o, "animation", -1),
			integer(o, "animation_frame", -1), integer(o, "pose_animation", -1), integer(o, "npc_id", actor.npcId));
		graphic(actor, sample, integer(o, "graphic", -1), integer(o, "graphic_height", 0));
		add(actor, actor.poses, sample);
	}

	private static void graphic(Actor actor, Sample sample, int id, int height)
	{
		if (id < 0 || id > 65535)
		{
			return;
		}
		// The same spot animation is reported every tick. Preserve its clock across
		// intermediate motion rows, but never across a despawn or a missing pose.
		Sample last = actor.poses.isEmpty() ? null : actor.poses.get(actor.poses.size() - 1);
		Presence state = actor.presence.isEmpty() ? null : actor.presence.get(actor.presence.size() - 1);
		if (last != null && last.plane == sample.plane && sample.t - last.t < 2
			&& (state == null || last.t >= state.t) && last.graphic != null && last.graphic.id == id)
		{
			sample.graphic = last.graphic.height == height ? last.graphic
				: new Footage.Graphic(id, height, last.graphic.start);
			return;
		}
		sample.graphic = new Footage.Graphic(id, height, sample.t);
	}

	private void motion(Scene s, double t, JsonArray a) throws IOException
	{
		long[] sample = new long[a.size()];
		for (int i = 0; i < sample.length; i++)
		{
			double value = num(a, i);
			if (value != Math.rint(value) || Math.abs(value) > 200_000_000)
			{
				throw new IOException("Invalid motion sample.");
			}
			sample[i] = (long) value;
		}
		Movement.Figure now = movement.read(sample);
		Actor moving = actor(s, now.id);
		add(moving, moving.motion, new Sample(t, now.x / 1000.0, now.y / 1000.0, plane(now.plane), now.orientation,
			now.animation, now.frame, now.pose, -1));
	}

	/** Scenery from the game files here. */
	private void scenery(Scene s, JsonObject p) throws IOException
	{
		JsonArray from = array(p, "squares"), without = array(p, "without");
		if (from.size() > MAX_SQUARES * 2 || from.size() % 2 != 0)
		{
			throw new IOException("Invalid map squares.");
		}
		List<Integer> ids = new ArrayList<>();
		for (int i = 0; i < from.size(); i += 2)
		{
			ids.add(from.get(i).getAsInt());
		}
		int next = 0, skip = without.size() == 0 ? -1 : without.get(0).getAsInt(), at = 0;
		for (MapSquares.Placed object : squares.scenery(ids, integer(p, "base_x", 0), integer(p, "base_y", 0)))
		{
			if (at++ == skip)
			{
				skip = ++next < without.size() ? skip + without.get(next).getAsInt() : -1;
				continue;
			}
			count(s);
			Scenery mapped = new Scenery(s.start, object.x, object.y, object.plane, object.id, object.type,
				object.orientation, object.kind, true);
			List<Scenery> track = s.objects.computeIfAbsent(mapped.key(), ignored -> new ArrayList<>());
			if (track.isEmpty())
			{
				track.add(mapped);
				touched.add(track);
			}
		}
	}

	/** Budgeted per scene as well: a raid loads a new instance per room. */
	private void count(Scene s) throws IOException
	{
		if (++s.objectEntries > MAX_SCENE_OBJECTS || ++objects > MAX_OBJECTS)
		{
			throw new IOException("Too many scene objects.");
		}
	}

	private void object(Scene s, double t, String scope, JsonObject j) throws IOException
	{
		count(s);
		boolean baseline = "baseline".equals(scope);
		Scenery object = scenery(j, baseline ? s.start : t, !"despawned".equals(scope));
		// Impostors may change between spawn and despawn; identity is the original object.
		List<Scenery> track = s.objects.computeIfAbsent(object.key(integer(j, "id", object.id)),
			ignored -> new ArrayList<>());
		if (baseline && !track.isEmpty())
		{
			// Rediscovery can pair a despawn with a new baseline.
			// Only the first sighting may be extended back to the start of this scene.
			Scenery previous = track.get(track.size() - 1);
			if (previous.present && previous.id == object.id)
			{
				return;
			}
			object = scenery(j, t, true);
		}
		track.add(object);
		touched.add(track);
	}

	private Scenery scenery(JsonObject j, double t, boolean present)
	{
		Scenery object = new Scenery(t,
			integer(j, "x", 0), integer(j, "y", 0),
			plane(integer(j, "plane", 0)), integer(j, "impostor_id", integer(j, "id", -1)),
			integer(j, "type", 10), integer(j, "orientation", 0) & 3, integer(j, "kind", 0), present);
		int animation = integer(j, "animation", -1);
		if (animation >= 0 && animation <= 65535)
		{
			object.animation = animation;
		}
		return object;
	}

	private Actor actor(Scene scene, String id) throws IOException
	{
		if (id.length() > 256)
		{
			throw new IOException("Actor identifier is too long.");
		}
		Actor a = scene.actors.get(id);
		if (a == null)
		{
			if (++actors > 16_384)
			{
				throw new IOException("Too many actors.");
			}
			a = new Actor(id);
			scene.actors.put(id, a);
		}
		return a;
	}

	private void add(Actor actor, List<Sample> track, Sample sample) throws IOException
	{
		if (++samples > 1_000_000)
		{
			throw new IOException("Too many motion samples.");
		}
		if (Math.abs(sample.x) > 100_000 || Math.abs(sample.y) > 100_000)
		{
			throw new IOException("Invalid actor coordinates.");
		}
		Sample previous = actor.lastAnimationSample;
		Presence lifecycle = actor.presence.isEmpty() ? null : actor.presence.get(actor.presence.size() - 1);
		if (previous != null && previous.plane == sample.plane && sample.t - previous.t < 2
			&& (lifecycle == null || previous.t >= lifecycle.t))
		{
			if (previous.pose == sample.pose)
			{
				sample.poseStart = previous.poseStart;
			}
			if (previous.animation == sample.animation && previous.frame == sample.frame)
			{
				sample.frameStart = previous.frameStart;
			}
		}
		actor.lastAnimationSample = sample;
		track.add(sample);
	}

	private static int plane(int value)
	{
		if (value < 0 || value > 3)
		{
			throw new IllegalArgumentException("Invalid plane");
		}
		return value;
	}

	private static int[] ints(JsonArray a, int max)
	{
		if (a.size() > max)
		{
			throw new IllegalArgumentException("Appearance array is too long");
		}
		int[] out = new int[a.size()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = (int) num(a, i);
		}
		return out;
	}

	private static double num(JsonArray a, int i)
	{
		return finite(a.get(i).getAsDouble());
	}

	private static double finite(double d)
	{
		if (!Double.isFinite(d))
		{
			throw new IllegalArgumentException("Non-finite number");
		}
		return d;
	}

	private static boolean present(JsonObject o, String key)
	{
		return o.has(key) && !o.get(key).isJsonNull();
	}

	private static double number(JsonObject o, String key, double fallback)
	{
		return present(o, key) ? finite(o.get(key).getAsDouble()) : fallback;
	}

	private static int integer(JsonObject o, String key, int fallback)
	{
		return (int) number(o, key, fallback);
	}

	private static boolean bool(JsonObject o, String key)
	{
		return present(o, key) && o.get(key).getAsBoolean();
	}

	private static String str(JsonObject o, String key, String fallback)
	{
		return present(o, key) ? o.get(key).getAsString() : fallback;
	}

	private static JsonObject obj(JsonObject o, String key)
	{
		return o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : new JsonObject();
	}

	private static JsonArray array(JsonObject o, String key)
	{
		return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
	}
}
