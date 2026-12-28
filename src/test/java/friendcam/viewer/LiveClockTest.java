package friendcam.viewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveClockTest
{
	private final LiveClock clock = new LiveClock();
	private long now = 1;

	private void run(double seconds, double end, double after, boolean sealed)
	{
		for (int i = 0; i < Math.round(seconds * 50); i++)
		{
			clock.tick(end, after, sealed, now += 20_000_000L);
		}
	}

	@Test
	public void waitsForACushionThenStartsNearTheEnd()
	{
		run(2, 3, 0, false);
		assertFalse(clock.playing());
		run(.02, 100, 0, false);
		assertTrue(clock.playing());
		assertEquals(96, clock.time(), .1);
	}

	/** An uneven upload, and up to half a second until the next poll. */
	private void staysBehind(int ticks, double most)
	{
		java.util.Random random = new java.util.Random(1);
		double chunk = ticks * .6, end = 0, next = chunk, arrives = chunk + .3, worst = 0;
		int stopped = 0;
		clock.pace(chunk);
		for (int i = 0; i < 50 * 170; i++)
		{
			double live = i / 50.0;
			if (live >= arrives)
			{
				end = next;
				next += chunk;
				arrives = next + .1 + random.nextDouble() * .7;
			}
			clock.tick(end, 0, false, now += 20_000_000L);
			if (live < 3 * chunk + 7)
			{
				continue;
			}
			if (!clock.playing())
			{
				stopped++;
			}
			worst = Math.max(worst, live - clock.time());
		}
		assertEquals(0, stopped);
		assertTrue("behind: " + worst, worst < most);
	}

	@Test
	public void twoTicksAreAboutFiveSecondsBehind()
	{
		staysBehind(2, 5.3);
	}

	@Test
	public void eightTicksAreAboutNineSecondsBehind()
	{
		staysBehind(8, 8.9);
	}

	@Test
	public void sixteenTicksAreAboutThirteenSecondsBehind()
	{
		staysBehind(16, 13.7);
	}

	@Test
	public void nonsenseAboutThePaceIsIgnored()
	{
		clock.pace(1e9);
		run(.02, 12.4, 0, false);
		assertTrue(clock.playing());
	}

	@Test
	public void stopsWhenItRunsDryAndWaitsBeforeGoingOn()
	{
		run(5, 4, 0, false);
		assertEquals(4, clock.time(), 0);
		assertFalse(clock.playing());
		run(1, 6, 0, false);
		assertEquals(4, clock.time(), 0);
		run(1, 7, 0, false);
		assertEquals(5, clock.time(), .1);
	}

	@Test
	public void hurriesBackThenJumpsWhenFarBehind()
	{
		run(.02, 4, 0, false);
		run(4, 10, 0, false);
		assertEquals(5, clock.time(), .1);
		run(4, 15, 0, false);
		assertEquals("still hurrying", 10, clock.time(), .1);
		run(2, 14, 0, false);
		assertEquals("back at the usual distance", 12, clock.time(), .1);
		run(.02, 60, 0, false);
		assertEquals(56, clock.time(), .1);
	}

	@Test
	public void playsAFinishedTakeToItsEndAndRollsIntoTheNext()
	{
		run(.02, 4, 0, false);
		run(5, 4, 3, true);
		assertEquals(4, clock.time(), 0);
		assertTrue(clock.playing());
		clock.next();
		run(1, 3, 0, false);
		assertEquals(1, clock.time(), .05);
	}

	/** Seconds behind the friend, and seconds stopped, after the friend goes from one pace to another. */
	private double[] change(int from, int to, double wait)
	{
		double end = 0, stopped = 0, cut = 0;
		int ticks = from;
		java.util.List<double[]> way = new java.util.ArrayList<>();
		for (int i = 0; i < 50 * (60 + wait); i++)
		{
			double live = i / 50.0;
			if (i % 30 == 0)
			{
				boolean changed = live >= 60 && ticks != to;
				if (changed)
				{
					ticks = to;
				}
				if (changed || live - cut >= (ticks - .5) * .6)
				{
					cut = live;
					way.add(new double[]{live + .6, live, ticks * .6});
				}
			}
			if (!way.isEmpty() && way.get(0)[0] <= live)
			{
				end = way.get(0)[1];
				clock.pace(way.remove(0)[2]);
			}
			clock.tick(end, 0, false, now += 20_000_000L);
			if (live > 60 && !clock.playing())
			{
				stopped += .02;
			}
		}
		return new double[]{60 + wait - clock.time(), stopped};
	}

	/** Every upload in change() takes .6 s; a restart may land up to a chunk early or late. */
	@Test
	public void aNewPaceMovesTheDelayAtOnce()
	{
		for (int[] c : new int[][]{{8, 2}, {8, 6}, {6, 8}, {8, 4}, {16, 8}, {2, 8}, {8, 16}, {2, 16}, {16, 2}})
		{
			double chunk = c[1] * .6, want = chunk + 2.8 + .6;
			String what = c[0] + " to " + c[1];
			double[] soon = new LiveClockTest().change(c[0], c[1], 2 * chunk + 3),
				late = new LiveClockTest().change(c[0], c[1], 60);
			assertEquals(what, want, soon[0], .7);
			assertEquals(what, want, late[0], .7);
			assertEquals(what + ": stops once at most", soon[1], late[1], .03);
			assertTrue(what + ": stopped " + late[1], late[1] <= (c[1] < c[0] ? .03 : 2 * chunk));
		}
	}

	/** Held for 6 seconds, and for 15 while the friend is in the Wilderness, from 60 to 120 seconds in. */
	@Test
	public void goingInAndOutOfTheWilderness()
	{
		for (int ticks : new int[]{2, 8, 16})
		{
			LiveClockTest test = new LiveClockTest();
			double chunk = ticks * .6, end = 0, release = 0, stopped = 0, outside = 0, inside = 0;
			test.clock.pace(chunk);
			java.util.Deque<double[]> way = new java.util.ArrayDeque<>();
			for (int i = 0; i < 50 * 240; i++)
			{
				double live = i / 50.0;
				if (i % (ticks * 30) == 0)
				{
					boolean wild = live > 60 && live - chunk < 120;
					release = Math.max(release, live + (wild ? 15 : 6));
					way.add(new double[]{release + .6, live});
				}
				while (!way.isEmpty() && way.peek()[0] <= live)
				{
					end = way.remove()[1];
				}
				test.clock.tick(end, 0, false, test.now += 20_000_000L);
				if (live > 50 && !test.clock.playing())
				{
					stopped += .02;
				}
				outside = i == 50 * 58 ? live - test.clock.time() : outside;
				inside = i == 50 * 118 ? live - test.clock.time() : inside;
			}
			double after = 240 - test.clock.time();
			assertEquals(6 + chunk + 2.8 + .6, outside, .8);
			assertTrue("inside: " + inside, inside > 15 + chunk);
			assertTrue("after: " + after, after < outside + 1.7);
			assertTrue("stopped: " + stopped, stopped < 9 + chunk);
		}
	}
}
