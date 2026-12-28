package friendcam.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public class MovementTest
{
	private final Movement out = new Movement(), in = new Movement();

	private JsonObject row()
	{
		JsonObject payload = new JsonObject();
		out.take(payload);
		if (payload.has("ids"))
		{
			payload.getAsJsonArray("ids").forEach(id -> in.name(id.getAsString()));
		}
		return payload;
	}

	private static long[] values(JsonArray sample)
	{
		long[] values = new long[sample.size()];
		for (int i = 0; i < values.length; i++)
		{
			values[i] = sample.get(i).getAsLong();
		}
		return values;
	}

	@Test
	public void everythingComesBack()
	{
		Random random = new Random(1);
		int[][] state = new int[5][7];
		for (int step = 0; step < 2000; step++)
		{
			int who = random.nextInt(state.length);
			int[] s = state[who];
			for (int i = 0; i < s.length; i++)
			{
				if (random.nextInt(3) == 0)
				{
					s[i] = i < 2 ? random.nextInt(16_000_000) : i == 2 ? random.nextInt(2048)
						: i < 5 ? random.nextInt(12_000) - 1 : i == 5 ? random.nextInt(4) : random.nextInt(30);
				}
			}
			out.add("npc:" + who, s[0], s[1], s[2], s[3], s[4], s[5], s[6]);
			Movement.Figure got = in.read(values(row().getAsJsonArray("samples").get(0).getAsJsonArray()));
			assertEquals("npc:" + who, got.id);
			assertArrayEquals(new long[]{s[0], s[1], s[2], s[3], s[4], s[5], s[3] < 0 ? 0 : s[6]},
				new long[]{got.x, got.y, got.orientation, got.animation, got.pose, got.plane, got.frame});
		}
	}

	@Test
	public void whatStaysTheSameIsLeftOff()
	{
		out.add("player", 1000, 2000, 512, -1, 808, 0, 0);
		assertEquals("{\"ids\":[\"player\"],\"samples\":[[0,1000,2000,512,-1,808]]}", row().toString());
		out.add("player", 1040, 2000, 512, -1, 808, 0, 9);
		out.add("npc:1", 5, 5, 0, -1, -1, 0, 0);
		out.add("player", 1040, 2000, 2040, 422, 808, 0, 3);
		assertEquals("{\"ids\":[\"npc:1\"],\"samples\":[[0,40],[1,5,5],[0,0,0,-520,422,808,0,3]]}", row().toString());
		assertEquals("{}", row().toString());
	}

	@Test
	public void nonsenseIsTurnedDown()
	{
		in.name("player");
		for (long[] bad : new long[][]{{}, {-1, 0}, {1, 0}, {1L << 32, 0}, new long[9]})
		{
			assertThrows(IllegalArgumentException.class, () -> in.read(bad));
		}
	}
}
