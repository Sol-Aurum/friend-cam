// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.viewer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the friend's camera has sent of one take, in compact form; no RuneLite objects and no retained JSON trees. */
final class Footage
{
	int revision;
	double duration;
	/** Seconds until the next chunk, by the friend's own setting. */
	double pace = LiveClock.LEAST;
	int rows;
	/** The friend's own camera; and their numbers and belongings, empty while not shared. */
	final List<State> views = new ArrayList<>(), stats = new ArrayList<>(),
		inventory = new ArrayList<>(), equipment = new ArrayList<>();
	final List<Scene> scenes = new ArrayList<>();
	final Map<String, List<Appearance>> appearances = new LinkedHashMap<>();

	/** The friend's own camera, turned smoothly between the moments it was noted. Null when it never was. */
	Viewpoint viewAt(double time)
	{
		int i = floor(views, time);
		if (i < 0)
		{
			return null;
		}
		int[] a = views.get(i).at, b = a;
		double f = 0;
		if (i + 1 < views.size())
		{
			b = views.get(i + 1).at;
			// It is only noted when it moves, so it sat still until just before the next one.
			double end = views.get(i + 1).t, start = Math.max(views.get(i).t, end - .1);
			f = Math.max(0, Math.min(1, (time - start) / Math.max(.001, end - start)));
		}
		int turn = ((b[0] - a[0] + 1024) & 2047) - 1024;
		return Viewpoint.of((float) (a[0] + turn * f), (float) (a[1] + (b[1] - a[1]) * f),
			(float) (a[2] + (b[2] - a[2]) * f) * Raster.FOCAL / Raster.HEIGHT);
	}

	Scene sceneAt(double time)
	{
		Scene result = scenes.get(0);
		for (Scene scene : scenes)
		{
			if (scene.start > time)
			{
				break;
			}
			result = scene;
		}
		return result;
	}

	Appearance appearance(String id, double time)
	{
		return at(appearances.get(id), time);
	}

	interface Timed
	{
		double time();
	}

	static <T extends Timed> int floor(List<T> list, double time)
	{
		if (list == null)
		{
			return -1;
		}
		int lo = 0, hi = list.size() - 1, found = -1;
		while (lo <= hi)
		{
			int mid = (lo + hi) >>> 1;
			if (list.get(mid).time() <= time)
			{
				found = mid;
				lo = mid + 1;
			}
			else
			{
				hi = mid - 1;
			}
		}
		return found;
	}

	static <T extends Timed> T at(List<T> list, double time)
	{
		int i = floor(list, time);
		return i < 0 ? null : list.get(i);
	}

	static final class Scene
	{
		final double start;
		final String dimension;
		final Map<String, Actor> actors = new LinkedHashMap<>();
		final WorldEffects effects = new WorldEffects();
		final List<List<Drop>> drops = new ArrayList<>();
		final Map<String, List<Boat>> boats = new LinkedHashMap<>();
		final Map<String, List<Scenery>> objects = new LinkedHashMap<>();
		// Indexed once on the reader thread so following the player never scans a whole region per frame.
		final Map<Long, List<List<Scenery>>> nearby = new LinkedHashMap<>();
		// Tracks already in nearby, so growing footage files each once.
		final Set<List<Scenery>> filed = Collections.newSetFromMap(new IdentityHashMap<>());
		final Terrain terrain = new Terrain();
		int objectEntries;

		Scene(double start, String dimension)
		{
			this.start = start;
			this.dimension = dimension;
			terrain.instance = dimension.startsWith("osrs:instance");
		}

		// In a mixed block, prepare the displaced paving before individual props.
		// Stable ordering keeps the order they came in within each layer.
		void sortNearby()
		{
			for (List<List<Scenery>> block : nearby.values())
			{
				block.sort(Comparator.comparingInt(track -> -track.get(0).plane));
			}
		}

		static long block(int x, int y, int plane)
		{
			return ((long) plane << 60) | ((x & 0x3fffffffL) << 30) | (y & 0x3fffffffL);
		}

		double height(double x, double y, int plane)
		{
			double h = terrain.surface(x, y, plane);
			return Double.isFinite(h) ? h : 0;
		}

		Sample origin(double time)
		{
			Actor player = actors.get("player");
			if (player != null)
			{
				Sample sample = player.sample(time);
				if (sample != null)
				{
					return sample;
				}
				if (!player.motion.isEmpty())
				{
					return player.motion.get(0);
				}
				if (!player.poses.isEmpty())
				{
					return player.poses.get(0);
				}
			}
			for (Actor actor : actors.values())
			{
				Sample sample = actor.sample(time);
				if (sample != null)
				{
					return sample;
				}
			}
			return null;
		}
	}

	/** Numbers that hold until the next. */
	static final class State implements Timed
	{
		final double t;
		final int[] at;

		State(double t, int[] at)
		{
			this.t = t;
			this.at = at;
		}

		public double time()
		{
			return t;
		}
	}

	static final class Hit implements Timed
	{
		final double t, end;
		final int type, amount;

		Hit(double t, double end, int type, int amount)
		{
			this.t = t;
			this.end = end;
			this.type = type;
			this.amount = amount;
		}

		public double time()
		{
			return t;
		}
	}

	static final class Drop implements Timed
	{
		final double start;
		double end = Double.POSITIVE_INFINITY;
		final int x, y, plane, id, quantity;
		long value = -1;

		Drop(double start, int x, int y, int plane, int id, int quantity)
		{
			this.start = start;
			this.x = x;
			this.y = y;
			this.plane = plane;
			this.id = id;
			this.quantity = quantity;
		}

		public double time()
		{
			return start;
		}
	}

	static final class Actor
	{
		final String id;
		int npcId = -1;
		final List<Sample> poses = new ArrayList<>();
		final List<Sample> motion = new ArrayList<>();
		final List<Presence> presence = new ArrayList<>();
		final List<Variant> variants = new ArrayList<>();
		/** Health ratio and scale, then up to two icons, the lower first, as sprite and frame. */
		final List<State> heads = new ArrayList<>();
		final List<Hit> hits = new ArrayList<>();
		Sample lastAnimationSample;

		Actor(String id)
		{
			this.id = id;
		}

		Sample sample(double time)
		{
			Sample coarse = at(poses, time);
			Presence state = at(presence, time);
			Variant shown = at(variants, time);
			if ((state != null && (!state.present || coarse == null || coarse.t < state.t))
				|| (shown != null && shown.id < 0))
			{
				return null;
			}
			if (coarse == null || time - coarse.t > 2)
			{
				return null;
			}
			int index = floor(motion, time);
			Sample fine = index < 0 ? null : motion.get(index);
			// A rejoin/plane change invalidates a previously held motion position.
			boolean precise = fine != null && fine.plane == coarse.plane && (state == null || fine.t >= state.t);
			Sample result = precise ? interpolate(motion, index, time) : interpolate(poses, floor(poses, time), time);
			result.npcId = shown == null ? coarse.npcId : shown.id;
			// Motion supplies sub-tile movement, only the tick pose carries the effect.
			result.graphic = coarse.graphic;
			result.slot = coarse.slot;
			result.precise = precise;
			return result;
		}

		private Sample interpolate(List<Sample> list, int index, double time)
		{
			if (index < 0)
			{
				return null;
			}
			Sample a = list.get(index), out = a.copy();
			if (index + 1 < list.size())
			{
				Sample b = list.get(index + 1);
				double gap = b.t - a.t;
				int boundary = floor(presence, a.t) + 1;
				boolean continuous = boundary >= presence.size() || presence.get(boundary).t > b.t;
				if (continuous && gap > 0 && gap <= 1.2 && a.plane == b.plane && Math.hypot(b.x - a.x, b.y - a.y) <= 8)
				{
					double f = Math.max(0, Math.min(1, (time - a.t) / gap));
					out.x += (b.x - a.x) * f;
					out.y += (b.y - a.y) * f;
					int turn = ((b.orientation - a.orientation + 1024) & 2047) - 1024;
					out.orientation = (a.orientation + (int) Math.round(turn * f)) & 2047;
				}
			}
			return out;
		}
	}

	static final class Graphic
	{
		final int id, height;
		final double start;

		Graphic(int id, int height, double start)
		{
			this.id = id;
			this.height = height;
			this.start = start;
		}
	}

	static final class Sample implements Timed
	{
		final double t;
		double poseStart, frameStart;
		double x, y;
		final int plane, animation, frame, pose;
		int orientation, npcId, slot = -1;
		Graphic graphic;
		boolean precise;

		Sample(double t, double x, double y, int plane, int orientation, int animation, int frame, int pose, int npcId)
		{
			this.t = t;
			this.poseStart = this.frameStart = t;
			this.x = x;
			this.y = y;
			this.plane = plane;
			this.orientation = orientation;
			this.animation = animation;
			this.frame = frame;
			this.pose = pose;
			this.npcId = npcId;
		}

		public double time()
		{
			return t;
		}

		Sample copy()
		{
			Sample copy = new Sample(t, x, y, plane, orientation, animation, frame, pose, npcId);
			copy.poseStart = poseStart;
			copy.frameStart = frameStart;
			copy.graphic = graphic;
			copy.slot = slot;
			copy.precise = precise;
			return copy;
		}
	}

	static final class Variant implements Timed
	{
		final double t;
		final int id;

		Variant(double t, int id)
		{
			this.t = t;
			this.id = id;
		}

		public double time()
		{
			return t;
		}
	}

	static final class Presence implements Timed
	{
		final double t;
		final boolean present;

		Presence(double t, boolean present)
		{
			this.t = t;
			this.present = present;
		}

		public double time()
		{
			return t;
		}
	}

	static final class Appearance implements Timed
	{
		final double t;
		final int[] equipment, colors;
		final boolean female;
		final int npcId;

		Appearance(double t, int[] equipment, int[] colors, boolean female, int npcId)
		{
			this.t = t;
			this.equipment = equipment;
			this.colors = colors;
			this.female = female;
			this.npcId = npcId;
		}

		public double time()
		{
			return t;
		}
	}

	static final class Scenery implements Timed
	{
		final double t;
		double animationStart;
		int animation = -1;
		final int x, y, plane, id, type, orientation, kind;
		final boolean present;

		Scenery(double t, int x, int y, int plane, int id, int type, int orientation, int kind, boolean present)
		{
			this.t = t;
			this.animationStart = t;
			this.x = x;
			this.y = y;
			this.plane = plane;
			this.id = id;
			this.type = type;
			this.orientation = orientation;
			this.kind = kind;
			this.present = present;
		}

		public double time()
		{
			return t;
		}

		// Only game objects can span several tiles. Walls and decorations use their anchor tile.
		double centreX(Definitions.ObjectDef def)
		{
			return x + (kind != 0 || def == null ? 1 : (orientation & 1) == 0 ? def.sizeX : def.sizeY) * .5;
		}

		double centreY(Definitions.ObjectDef def)
		{
			return y + (kind != 0 || def == null ? 1 : (orientation & 1) == 0 ? def.sizeY : def.sizeX) * .5;
		}

		String key()
		{
			return key(id);
		}

		String key(int originalId)
		{
			return x + ":" + y + ":" + plane + ":" + kind + ":" + originalId + ":" + type + ":" + orientation;
		}
	}
}
