package friendcam.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The short form of movement, for both sides. A figure is named once per take and is a number after that. Its samples
 * are [number, x, y, turn, animation, pose, plane, frame]: the first three after the number are the change since its
 * last sample, and whatever stayed the same is left off the end. A frame left off is 0.
 */
public final class Movement
{
	/** Everything known of one figure. Positions are in thousandths of a tile. */
	public static final class Figure
	{
		public final String id;
		private final int number;
		public long x, y;
		public int orientation, animation = -1, pose = -1, plane, frame;

		private Figure(String id, int number)
		{
			this.id = id;
			this.number = number;
		}
	}

	private static final int LONGEST = 8, MAX_FIGURES = 16_384;
	private final List<Figure> figures = new ArrayList<>();
	private final Map<String, Figure> byId = new HashMap<>();
	private JsonArray names = new JsonArray(), samples = new JsonArray();

	/** Adds where a figure is now to the next row. */
	public void add(String id, long x, long y, int orientation, int animation, int pose, int plane, int frame)
	{
		Figure figure = byId.get(id);
		if (figure == null)
		{
			figure = new Figure(id, figures.size());
			figures.add(figure);
			byId.put(id, figure);
			names.add(id);
		}
		int turn = ((orientation - figure.orientation + 1024) & 2047) - 1024;
		// The viewer has no use for the frame of no animation.
		int shown = animation < 0 ? 0 : frame;
		long[] values = {figure.number, x - figure.x, y - figure.y, turn, animation, pose, plane, shown};
		long[] same = {-1, 0, 0, 0, figure.animation, figure.pose, figure.plane, 0};
		int length = LONGEST;
		while (length > 1 && values[length - 1] == same[length - 1])
		{
			length--;
		}
		JsonArray sample = new JsonArray(length);
		for (int i = 0; i < length; i++)
		{
			sample.add(values[i]);
		}
		samples.add(sample);
		figure.x = x;
		figure.y = y;
		figure.orientation = orientation & 2047;
		figure.animation = animation;
		figure.pose = pose;
		figure.plane = plane;
	}

	public int waiting()
	{
		return samples.size();
	}

	/** Moves what was added into a row. */
	public void take(JsonObject payload)
	{
		if (names.size() > 0)
		{
			payload.add("ids", names);
			names = new JsonArray();
		}
		if (samples.size() > 0)
		{
			payload.add("samples", samples);
			samples = new JsonArray();
		}
	}

	/** Learns a name announced by the other side. */
	public void name(String id)
	{
		if (figures.size() >= MAX_FIGURES)
		{
			throw new IllegalArgumentException("Too many figures");
		}
		figures.add(new Figure(id, figures.size()));
	}

	/** Brings the figure a sample is about up to date. Numbers in it must have been checked to be whole. */
	public Figure read(long[] sample)
	{
		if (sample.length < 1 || sample.length > LONGEST || sample[0] < 0 || sample[0] >= figures.size())
		{
			throw new IllegalArgumentException("Invalid motion sample");
		}
		Figure figure = figures.get((int) sample[0]);
		long[] now = {0, 0, 0, 0, figure.animation, figure.pose, figure.plane, 0};
		System.arraycopy(sample, 0, now, 0, sample.length);
		figure.x += now[1];
		figure.y += now[2];
		figure.orientation = (int) (figure.orientation + now[3]) & 2047;
		figure.animation = (int) now[4];
		figure.pose = (int) now[5];
		figure.plane = (int) now[6];
		figure.frame = (int) now[7];
		return figure;
	}
}
