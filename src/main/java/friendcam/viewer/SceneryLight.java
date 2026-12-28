package friendcam.viewer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Blends light across adjoining scenery, such as cave walls: vertices that meet share normals, and faces between two
 * pieces are hidden. The game does this at scene load, but models loaded one by one are lit separately. Worker thread
 * only.
 */
final class SceneryLight
{
	static final int HIDDEN = -1;
	/** The game's sun for scenery. */
	private static final int X = -50, Y = -10, Z = -50, LENGTH = 71;

	static final class Material
	{
		final int ambient, contrast, layer;

		/** Only pieces in the same layer touch. */
		Material(int ambient, int contrast, int layer)
		{
			this.ambient = ambient;
			this.contrast = contrast;
			this.layer = layer;
		}
	}

	private List<FloatingFrame.Instance> last = List.of();
	// One entry a vertex of every piece.
	private long[] place = new long[0];
	private float[] normals = new float[0];
	private int[] owner = new int[0], next = new int[0], table = new int[0];

	void apply(List<FloatingFrame.Instance> underBridge, List<FloatingFrame.Instance> scenery)
	{
		List<FloatingFrame.Instance> pieces = new ArrayList<>();
		for (FloatingFrame.Instance piece : underBridge)
		{
			if (piece.material != null)
			{
				pieces.add(piece);
			}
		}
		for (FloatingFrame.Instance piece : scenery)
		{
			if (piece.material != null)
			{
				pieces.add(piece);
			}
		}
		// Compares identities: Instance has no equals.
		if (pieces.equals(last))
		{
			return;
		}
		last = pieces;
		int count = 0;
		for (FloatingFrame.Instance piece : pieces)
		{
			count += piece.mesh.vertexCount();
		}
		if (place.length < count)
		{
			place = new long[count];
			normals = new float[count * 4];
			owner = new int[count];
			next = new int[count];
		}
		Arrays.fill(normals, 0, count * 4, 0);
		int at = 0;
		for (int i = 0; i < pieces.size(); i++)
		{
			measure(pieces.get(i), i, at);
			at += pieces.get(i).mesh.vertexCount();
		}
		join(count);
		at = 0;
		for (FloatingFrame.Instance piece : pieces)
		{
			paint(piece, at);
			at += piece.mesh.vertexCount();
		}
	}

	private void measure(FloatingFrame.Instance piece, int index, int from)
	{
		Mesh mesh = piece.mesh;
		float[] v = mesh.vertices;
		for (int i = 0; i < mesh.vertexCount(); i++)
		{
			long x = Math.round(piece.x * 128 + v[i * 3]) & 0x3fffffL,
				y = Math.round(piece.y * 128 + v[i * 3 + 2]) & 0x3fffffL;
			long up = Math.round(piece.ground(i) - v[i * 3 + 1]) & 0xffffL;
			place[from + i] = (long) piece.material.layer << 60 | x << 38 | y << 16 | up;
			owner[from + i] = index;
		}
		for (int face = 0; face < mesh.faceCount(); face++)
		{
			if (mesh.unlit[face] < 0)
			{
				continue;
			}
			int a = mesh.a(face), b = mesh.b(face), c = mesh.c(face);
			float x1 = v[b * 3] - v[a * 3], y1 = down(piece, b) - down(piece, a), z1 = v[b * 3 + 2] - v[a * 3 + 2];
			float x2 = v[c * 3] - v[a * 3], y2 = down(piece, c) - down(piece, a), z2 = v[c * 3 + 2] - v[a * 3 + 2];
			float x = y1 * z2 - y2 * z1, y = z1 * x2 - z2 * x1, z = x1 * y2 - x2 * y1;
			float length = (float) Math.sqrt(x * x + y * y + z * z);
			if (length == 0)
			{
				length = 1;
			}
			for (int corner : new int[]{a, b, c})
			{
				int n = (from + corner) * 4;
				normals[n] += x * 256 / length;
				normals[n + 1] += y * 256 / length;
				normals[n + 2] += z * 256 / length;
				normals[n + 3]++;
			}
		}
	}

	private static float down(FloatingFrame.Instance piece, int vertex)
	{
		return piece.mesh.vertices[vertex * 3 + 1] - (piece.lift == null ? 0 : piece.lift[vertex]);
	}

	/** Chains the vertices that are in one place. */
	private void join(int count)
	{
		int size = Integer.highestOneBit(Math.max(16, count)) * 4;
		if (table.length < size)
		{
			table = new int[size];
		}
		size = table.length;
		Arrays.fill(table, -1);
		for (int i = 0; i < count; i++)
		{
			next[i] = -1;
			// Used by no face that is lit this way.
			if (normals[i * 4 + 3] == 0)
			{
				continue;
			}
			long hash = place[i] * 0x9E3779B97F4A7C15L;
			int slot = (int) (hash >>> 40) & size - 1;
			while (table[slot] >= 0 && place[table[slot]] != place[i])
			{
				slot = slot + 1 & size - 1;
			}
			next[i] = table[slot];
			table[slot] = i;
		}
		// Every vertex of a chain needs all of it, so close each into a ring.
		for (int first : table)
		{
			if (first < 0)
			{
				continue;
			}
			int end = first;
			while (next[end] >= 0)
			{
				end = next[end];
			}
			next[end] = first;
		}
	}

	private void paint(FloatingFrame.Instance piece, int from)
	{
		Mesh mesh = piece.mesh;
		int[] light = new int[mesh.vertexCount()], colors = new int[mesh.faceCount() * 3], own = new int[3];
		for (int i = 0; i < light.length; i++)
		{
			float x = 0, y = 0, z = 0, n = 0;
			int at = from + i;
			if (next[at] < 0)
			{
				continue;
			}
			do
			{
				// Corners of one piece that merely touch stay sharp.
				if (at == from + i || owner[at] != owner[from + i])
				{
					x += normals[at * 4];
					y += normals[at * 4 + 1];
					z += normals[at * 4 + 2];
					n += normals[at * 4 + 3];
				}
				at = next[at];
			}
			while (at != from + i);
			int strength = LENGTH * piece.material.contrast >> 8;
			light[i] = (int) ((X * x + Y * y + Z * z) / (strength * n)) + piece.material.ambient;
		}
		for (int face = 0; face < mesh.faceCount(); face++)
		{
			int unlit = mesh.unlit[face], a = mesh.a(face), b = mesh.b(face), c = mesh.c(face);
			if (unlit < 0)
			{
				mesh.colors(face, own);
			}
			else if (between(from + a, from + b, from + c))
			{
				own[0] = HIDDEN;
			}
			else
			{
				own[0] = shade(unlit, light[a], mesh.material(face));
				own[1] = shade(unlit, light[b], mesh.material(face));
				own[2] = shade(unlit, light[c], mesh.material(face));
			}
			System.arraycopy(own, 0, colors, face * 3, 3);
		}
		piece.colors = colors;
	}

	/** All three corners also belong to one other piece. */
	private boolean between(int a, int b, int c)
	{
		for (int at = next[a]; at != a; at = next[at])
		{
			if (owner[at] != owner[a] && shares(b, owner[at]) && shares(c, owner[at]))
			{
				return true;
			}
		}
		return false;
	}

	private boolean shares(int vertex, int piece)
	{
		for (int at = next[vertex]; at != vertex; at = next[at])
		{
			if (owner[at] == piece)
			{
				return true;
			}
		}
		return false;
	}

	private static int shade(int unlit, int light, int material)
	{
		int level = material >= 0 ? light : (unlit & 127) * light >> 7;
		return Mesh.color(unlit & 0xff80 | Math.max(2, Math.min(126, level)), material);
	}
}
