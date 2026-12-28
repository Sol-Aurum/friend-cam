// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.viewer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Timed world graphics belonging to one scene. All indexing runs on the reader thread. */
final class WorldEffects
{
	static final int MAX_ATTEMPTS = 12;
	private static final int MAX_SLOTS = 64;
	private final List<Event> events = new ArrayList<>();
	private final Map<Integer, Event> stationary = new HashMap<>();
	final List<List<Event>> slots = new ArrayList<>();
	/** How many of the slots, from the first, hold projectiles. */
	private int flights;

	private static double number(JsonElement value)
	{
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
		{
			return Double.NaN;
		}
		double n = value.getAsDouble();
		return Double.isFinite(n) ? n : Double.NaN;
	}

	static int integer(JsonElement value, int max)
	{
		double n = number(value);
		return n >= 0 && n <= max && n == Math.rint(n) ? (int) n : -1;
	}

	private static double optional(JsonObject p, String key)
	{
		return p.has(key) ? number(p.get(key)) : 0;
	}

	private static JsonArray array(JsonElement e)
	{
		return e != null && e.isJsonArray() ? e.getAsJsonArray() : null;
	}

	int graphics(double time, JsonObject p, int remaining)
	{
		JsonArray spawn = array(p.get("spawn")), ran = array(p.get("ran")), end = array(p.get("end"));
		int count = 0;
		if (spawn != null)
		{
			for (int i = 0; i < spawn.size() && count < remaining; i++)
			{
				JsonArray values = array(spawn.get(i));
				if (values == null || values.size() != 7)
				{
					continue;
				}
				int key = integer(values.get(0), Integer.MAX_VALUE), id = integer(values.get(1), 65535);
				int plane = integer(values.get(4), 3), frame = integer(values.get(6), 65535);
				double x = number(values.get(2)), y = number(values.get(3)), height = number(values.get(5));
				double elapsed = ran != null && i < ran.size() ? number(ran.get(i)) : 0;
				if (key < 1 || id < 0 || plane < 0 || frame < 0 || stationary.containsKey(key)
					|| !(x >= 0 && x <= 65535 && y >= 0 && y <= 65535 && Math.abs(height) <= 1_000_000
						&& elapsed >= 0 && elapsed <= 10800))
				{
					continue;
				}
				Event event = new Event(id, time, Double.POSITIVE_INFINITY, frame, elapsed,
					new Point(null, x, y, plane), height, null, 0, 0, 0);
				events.add(event);
				stationary.put(key, event);
				count++;
			}
		}
		if (end != null)
		{
			for (JsonElement key : end)
			{
				Event event = stationary.get(integer(key, Integer.MAX_VALUE));
				if (event != null)
				{
					event.end = Math.min(event.end, time);
				}
			}
		}
		return count;
	}

	boolean projectile(double time, JsonObject p)
	{
		int id = integer(p.get("graphic"), 65535);
		double start = time + number(p.get("start_in")), end = time + number(p.get("end_in"));
		double h0 = optional(p, "start_height"), h1 = optional(p, "end_height");
		double slope = optional(p, "slope"), lead = optional(p, "start_pos");
		if (id < 0 || !(end > start && end - start < 30 && Math.abs(start - time) < 30
			&& Math.abs(h0) <= 65535 && Math.abs(h1) <= 65535 && Math.abs(slope) <= 255
			&& lead >= 0 && lead <= 65535))
		{
			return false;
		}
		Point from = endpoint(p.get("source"), p.get("from")), to = endpoint(p.get("target"), p.get("to"));
		if (from == null || to == null)
		{
			return false;
		}
		events.add(new Event(id, start, end, 0, 0, from, h0, to, h1, slope, lead));
		return true;
	}

	private static Point endpoint(JsonElement actor, JsonElement tile)
	{
		String id = actor != null && actor.isJsonPrimitive() && actor.getAsJsonPrimitive().isString()
			? actor.getAsString()
			: null;
		if (id != null && (id.isEmpty() || id.length() > 256))
		{
			id = null;
		}
		JsonArray point = array(tile);
		if (point != null && point.size() == 3)
		{
			int x = integer(point.get(0), 65535), y = integer(point.get(1), 65535), plane = integer(point.get(2), 3);
			if (x >= 0 && y >= 0 && plane >= 0)
			{
				return new Point(id, x + .5, y + .5, plane);
			}
		}
		return id == null ? null : new Point(id, 0, 0, -1);
	}

	/**
	 * Files the effects that arrived since the last call. One still showing can be ended by a later row.
	 * A frame only has time for the first few slots, so projectiles come first and always leave room for the others.
	 */
	void append()
	{
		events.sort(Comparator.comparingDouble(Event::time));
		for (Event event : events)
		{
			if (event.to != null)
			{
				file(event, 0, flights, flights < MAX_SLOTS - MAX_ATTEMPTS);
			}
		}
		for (Event event : events)
		{
			if (event.to == null)
			{
				file(event, flights, slots.size(), slots.size() < MAX_SLOTS);
			}
		}
		events.clear();
		stationary.values().removeIf(event -> event.end < Double.POSITIVE_INFINITY);
	}

	/** Into the first slot of its kind that is free by then, or a new one after those. */
	private void file(Event event, int first, int end, boolean room)
	{
		if (event.end <= event.start)
		{
			return;
		}
		for (List<Event> slot : slots.subList(first, end))
		{
			if (slot.get(slot.size() - 1).end <= event.start)
			{
				slot.add(event);
				return;
			}
		}
		if (!room)
		{
			return;
		}
		List<Event> slot = new ArrayList<>();
		slot.add(event);
		slots.add(end, slot);
		if (event.to != null)
		{
			flights++;
		}
	}

	static final class Point
	{
		final String actor;
		final double x, y;
		final int plane;

		Point(String actor, double x, double y, int plane)
		{
			this.actor = actor;
			this.x = x;
			this.y = y;
			this.plane = plane;
		}

		Point at(Footage.Scene scene, CacheModels models, double time)
		{
			Footage.Actor track = actor == null ? null : scene.actors.get(actor);
			Footage.Sample pose = track == null ? null : track.sample(time);
			if (pose == null)
			{
				return this;
			}
			int npc = pose.npcId >= 0 ? pose.npcId : track.npcId;
			double offset = npc < 0 || pose.precise ? 0 : (models.npcSize(npc) - 1) * .5;
			return new Point(null, pose.x + offset, pose.y + offset, pose.plane);
		}
	}

	static final class Event implements Footage.Timed
	{
		final int id, frame;
		final double start, elapsed, h0, h1, slope, lead;
		final Point from, to;
		double end;

		Event(int id, double start, double end, int frame, double elapsed,
			Point from, double h0, Point to, double h1, double slope, double lead)
		{
			this.id = id;
			this.frame = frame;
			this.start = start;
			this.end = end;
			this.elapsed = elapsed;
			this.from = from;
			this.to = to;
			this.h0 = h0;
			this.h1 = h1;
			this.slope = slope;
			this.lead = lead;
		}

		public double time()
		{
			return start;
		}

		Place at(Footage.Scene scene, CacheModels models, int plane, double time)
		{
			if (!(time >= start && time < end))
			{
				return null;
			}
			if (to == null)
			{
				return from.plane == plane ? new Place(from.x, from.y, h0, 0, 0) : null;
			}
			Point a = from.at(scene, models, start), b = to.at(scene, models, time);
			if (a.plane != plane || b.plane != plane)
			{
				return null;
			}
			// Work in fractions of the flight to avoid dividing by the span twice.
			double dx = b.x - a.x, dy = b.y - a.y, tiles = Math.hypot(dx, dy);
			double u = (time - start) / (end - start), skip = tiles > 0 ? Math.min(1, lead / (tiles * 128)) : 0;
			double f = skip + u * (1 - skip), run = tiles * (1 - skip) * 128;
			double rise = run * Math.tan(slope * Math.PI / 128), curve = h1 - h0 - rise;
			double height = h0 + u * (rise + u * curve);
			if (!(Math.abs(height) <= 1_000_000))
			{
				return null;
			}
			int yaw = (1024 + (int) Math.round(Math.atan2(dx, dy) / Raster.ANGLE)) & 2047;
			int pitch = run > 0 ? (int) Math.round(Math.atan2(rise + 2 * u * curve, run) / Raster.ANGLE) : 0;
			return new Place(a.x + f * dx, a.y + f * dy, height, yaw, pitch);
		}
	}

	static final class Place
	{
		final double x, y, height;
		final int yaw, pitch;

		Place(double x, double y, double height, int yaw, int pitch)
		{
			this.x = x;
			this.y = y;
			this.height = height;
			this.yaw = yaw;
			this.pitch = pitch;
		}
	}
}
