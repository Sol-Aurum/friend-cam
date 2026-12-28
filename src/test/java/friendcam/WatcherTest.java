package friendcam;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

/** Asks for chunks when they are due, against a relay where each turns up at a set time. */
public class WatcherTest
{
	private final long[] now = {100_000};
	private final Map<String, Long> ready = new HashMap<>();
	private final Map<String, Double> length = new HashMap<>();
	private final Map<String, Boolean> last = new HashMap<>();
	private final List<String> got = new ArrayList<>();
	private final List<Relay.Take> takes = new ArrayList<>();
	private int asked, expecting;
	private long latest;
	private final Watcher watcher = new Watcher("m", "Host", this::get, new Watcher.Screen()
	{
		@Override
		public void chunk(long take, Relay.Chunk chunk)
		{
			String key = got.get(got.size() - 1);
			latest = Math.max(latest, now[0] - ready.get(key));
		}

		@Override
		public void skipTo(long take)
		{
			got.add("skip");
		}

		@Override
		public void trouble(String why)
		{
		}
	}, () -> now[0]);

	private Relay.Chunk get(String member, long take, int number)
	{
		asked++;
		String key = take + "/" + number;
		if (ready.getOrDefault(key, Long.MAX_VALUE) > now[0])
		{
			return null;
		}
		got.add(key);
		JsonObject time = new JsonObject();
		time.addProperty("type", "friendcam.time");
		Double next = length.get(key);
		if (next != null)
		{
			time.addProperty("next_s", next);
		}
		return new Relay.Chunk(List.of(time), last.getOrDefault(key, false));
	}

	private void chunk(String key, long at, Double next)
	{
		ready.put(key, at);
		length.put(key, next);
	}

	private void take(long id, int chunks)
	{
		Relay.Take take = new Relay.Take();
		take.id = id;
		take.chunks = chunks;
		takes.add(take);
		watcher.known(takes);
	}

	/** Polls every half second, as the plugin does. */
	private void run(long millis) throws Exception
	{
		asked = expecting = 0;
		latest = 0;
		for (long end = now[0] + millis; now[0] < end; now[0] += 500)
		{
			watcher.poll();
			expecting += watcher.expecting() ? 1 : 0;
		}
	}

	@Test
	public void asksOnlyWhenTheNextIsDue() throws Exception
	{
		take(1, 3);
		for (int i = 0; i < 40; i++)
		{
			// Three are waiting already. Uploads are not exactly on time.
			chunk("1/" + i, 100_000 + (i - 2) * 4800 + (i > 2 ? i * 37 % 200 : 0), 4.8);
		}
		run(500);
		assertEquals("all that is there at once", List.of("1/0", "1/1", "1/2"), got);
		run(97_000);
		assertEquals(23, got.size());
		assertTrue("asked " + asked + " times for 20 chunks", asked <= 60);
		assertTrue("late by " + latest, latest <= 500);
	}

	@Test
	public void aFriendWhoSendsMoreOftenIsCaughtUpWith() throws Exception
	{
		take(1, 1);
		chunk("1/0", 100_000, 9.6);
		chunk("1/1", 102_000, 9.6);
		// The setting was changed: one early, and from then on every 1.2 seconds.
		for (int i = 2; i < 60; i++)
		{
			chunk("1/" + i, 103_000 + (i - 2) * 1200, 1.2);
		}
		run(12_000);
		run(20_000);
		assertTrue("late by " + latest, latest <= 700);
	}

	@Test
	public void anUploadThatWasHeldUpDoesNotSetTheRhythm() throws Exception
	{
		take(1, 1);
		chunk("1/0", 100_000, 4.8);
		chunk("1/1", 104_800, 4.8);
		chunk("1/2", 109_600 + 4000, 4.8);
		for (int i = 3; i < 20; i++)
		{
			chunk("1/" + i, 100_000 + i * 4800, 4.8);
		}
		run(50_000);
		assertTrue("late by " + latest, latest <= 500);
	}

	@Test
	public void withoutALengthItKeepsAsking() throws Exception
	{
		take(1, 1);
		chunk("1/0", 100_000, null);
		chunk("1/1", 101_000, null);
		run(5000);
		assertEquals(2, got.size());
		assertEquals(11, asked);
	}

	@Test
	public void theNextTakeIsNotAskedAboutTooSoonEither() throws Exception
	{
		take(1, 1);
		chunk("1/0", 100_000, 4.8);
		chunk("1/1", 101_000, 4.8);
		last.put("1/1", true);
		run(4500);
		assertEquals("no extra beats yet", 0, expecting);
		run(1500);
		assertTrue(expecting > 0);
		take(2, 1);
		chunk("2/0", now[0], 4.8);
		run(500);
		assertEquals(List.of("1/0", "1/1", "2/0"), got);
	}
}
