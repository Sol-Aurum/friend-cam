package friendcam.capture;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;

/**
 * The scenery the game's own map files put in the world. The camera leaves out what these already say, and the viewer
 * fills it in from its own copy, so both have to list it in the same order. Client thread only.
 */
public final class MapSquares
{
	/** One of a map square's files, or null when the game does not have it (yet). */
	public interface Source
	{
		byte[] file(int square, int file);
	}

	/** Where an object stands, and what it is, as SceneCapture writes it. */
	public static final class Placed
	{
		public final int x, y, plane, id, kind, type, orientation;
		final long signature;

		private Placed(int x, int y, int plane, long signature)
		{
			this.x = x;
			this.y = y;
			this.plane = plane;
			this.signature = signature;
			id = SceneCapture.id(signature);
			kind = SceneCapture.kind(signature);
			type = SceneCapture.type(signature);
			orientation = SceneCapture.orientation(signature);
		}
	}

	private static final class Square
	{
		int hash;
		final List<Placed> all = new ArrayList<>();
	}

	private static final int MAPS = 5, TERRAIN = 0, OBJECTS = 1, KEPT = 16;
	private static final int TILES = 4 * 64 * 64, BRIDGE = 2;
	private final Source source;
	private final Map<Integer, Square> squares = new LinkedHashMap<>(16, .75f, true);

	public MapSquares(Source source)
	{
		this.source = source;
	}

	public static MapSquares of(Client client)
	{
		return new MapSquares((square, file) ->
		{
			IndexDataBase maps = client.getIndex(MAPS);
			return maps == null ? null : maps.loadData(square, file);
		});
	}

	/** Those a loaded scene touches, by ID. */
	static List<Integer> under(int baseX, int baseY)
	{
		List<Integer> all = new ArrayList<>();
		for (int x = baseX >> 6; x <= baseX + GroundRows.SIZE - 1 >> 6; x++)
		{
			for (int y = baseY >> 6; y <= baseY + GroundRows.SIZE - 1 >> 6; y++)
			{
				all.add(x << 8 | y);
			}
		}
		return all;
	}

	/** Says whether two players have the same square. Null when it is not here, though asking makes the game fetch it. */
	public Integer hash(int id)
	{
		Square square = square(id);
		return square == null ? null : square.hash;
	}

	/** What the squares put in the scene, always in the same order. All of them have to be here. */
	public List<Placed> scenery(List<Integer> ids, int baseX, int baseY)
	{
		List<Placed> all = new ArrayList<>();
		for (int id : ids)
		{
			for (Placed object : square(id).all)
			{
				if (object.x >= baseX && object.y >= baseY && object.x < baseX + GroundRows.SIZE
					&& object.y < baseY + GroundRows.SIZE)
				{
					all.add(object);
				}
			}
		}
		return all;
	}

	private Square square(int id)
	{
		Square square = squares.get(id);
		if (square != null)
		{
			return square;
		}
		try
		{
			byte[] terrain = source.file(id, TERRAIN), objects = source.file(id, OBJECTS);
			if (terrain == null || objects == null)
			{
				return null;
			}
			square = read(id, terrain, objects);
		}
		catch (RuntimeException unreadable)
		{
			return null;
		}
		if (squares.size() >= KEPT)
		{
			squares.remove(squares.keySet().iterator().next());
		}
		squares.put(id, square);
		return square;
	}

	private static Square read(int id, byte[] terrain, byte[] objects)
	{
		Square square = new Square();
		CRC32 crc = new CRC32();
		crc.update(terrain);
		crc.update(objects);
		square.hash = (int) crc.getValue();
		boolean[] bridges = bridges(ByteBuffer.wrap(terrain));
		ByteBuffer in = ByteBuffer.wrap(objects);
		int object = -1;
		for (int more = step(in, true); more != 0; more = step(in, true))
		{
			object += more;
			int at = 0;
			for (int next = step(in, false); next != 0; next = step(in, false))
			{
				at += next - 1;
				int shape = in.get() & 255, type = shape >> 2, plane = at >> 12 & 3;
				// The game moves a bridge's floors down one. SceneCapture keeps what is below the deck in 3.
				if (bridges[at & 4095])
				{
					plane = plane == 0 ? 3 : plane - 1;
				}
				square.all.add(new Placed((id >> 8 << 6) + (at >> 6 & 63), ((id & 255) << 6) + (at & 63), plane,
					SceneCapture.signature(object, kind(type), type | (shape & 3) << 6)));
			}
		}
		return square;
	}

	private static int kind(int type)
	{
		return type < 4 ? SceneCapture.KIND_WALL : type < 9 ? SceneCapture.KIND_DECORATIVE
			: type == 22 ? SceneCapture.KIND_GROUND : SceneCapture.KIND_GAME;
	}

	/** One or two bytes. A long step can come in several parts. */
	private static int step(ByteBuffer in, boolean parts)
	{
		int total = 0, part;
		do
		{
			part = in.get(in.position()) >= 0 ? in.get() : (in.getShort() & 65535) - 32768;
			total += part;
		}
		while (parts && part == 32767);
		return total;
	}

	private static boolean[] bridges(ByteBuffer in)
	{
		boolean[] bridges = new boolean[4096];
		for (int tile = 0; tile < TILES; tile++)
		{
			for (int code = in.getShort() & 65535; code != 0; code = in.getShort() & 65535)
			{
				if (code == 1)
				{
					in.get();
					break;
				}
				if (code <= 49)
				{
					in.getShort();
				}
				else if (code <= 81 && tile >> 12 == 1)
				{
					bridges[tile & 4095] = (code - 49 & BRIDGE) != 0;
				}
			}
		}
		return bridges;
	}
}
