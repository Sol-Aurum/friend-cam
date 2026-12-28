// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.viewer;

/** Where the picture is seen from, relative to the friend, in game angle units, tiles and local units. */
final class Viewpoint
{
	static final Viewpoint HOME = new Viewpoint(0, 290, 2300, 0, 0);
	final float yaw, pitch, distance, x, y;

	private Viewpoint(float yaw, float pitch, float distance, float x, float y)
	{
		this.yaw = yaw;
		this.pitch = pitch;
		this.distance = distance;
		this.x = x;
		this.y = y;
	}

	/** Nearest to what the viewer can do. */
	static Viewpoint of(float yaw, float pitch, float distance)
	{
		return new Viewpoint(yaw % 2048, clamp(pitch, 64, 500), clamp(distance, 490, 4800), 0, 0);
	}

	/** Which way it looks and from how far, not what it was dragged over to. */
	String save()
	{
		return Math.round(yaw) + "," + Math.round(pitch) + "," + Math.round(distance);
	}

	static Viewpoint saved(String text)
	{
		if (text == null || !text.matches("-?\\d{1,5},\\d{1,5},\\d{1,5}"))
		{
			return HOME;
		}
		String[] part = text.split(",");
		return of(Integer.parseInt(part[0]), Integer.parseInt(part[1]), Integer.parseInt(part[2]));
	}

	boolean same(Viewpoint other)
	{
		return other != null && yaw == other.yaw && pitch == other.pitch && distance == other.distance && x == other.x
			&& y == other.y;
	}

	Viewpoint drag(float dx, float dy, boolean pan)
	{
		if (!pan)
		{
			return new Viewpoint((yaw - dx * 3) % 2048, clamp(pitch + dy * 2, 64, 500), distance, x, y);
		}
		float sin = (float) Math.sin(yaw * Raster.ANGLE), cos = (float) Math.cos(yaw * Raster.ANGLE);
		float scale = distance / (128 * Raster.FOCAL);
		float right = -dx * scale, forward = dy * scale / (float) Math.sin(pitch * Raster.ANGLE);
		return new Viewpoint(yaw, pitch, distance,
			clamp(x + right * cos - forward * sin, -10, 10), clamp(y + right * sin + forward * cos, -10, 10));
	}

	Viewpoint zoom(int steps)
	{
		float d = distance * (float) Math.pow(1.14, steps);
		return new Viewpoint(yaw, pitch, clamp(d, 490, 4800), x, y);
	}

	private static float clamp(float n, float min, float max)
	{
		return Math.max(min, Math.min(max, n));
	}
}
