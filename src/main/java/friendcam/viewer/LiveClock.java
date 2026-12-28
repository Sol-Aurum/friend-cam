package friendcam.viewer;

/**
 * Position in the take being shown, in seconds. Buffers a few seconds, waits when the buffer is empty, and speeds up or
 * jumps when it is too full.
 */
final class LiveClock
{
	/** The shortest and longest chunks believed, in seconds. */
	static final double LEAST = 1.2, MOST = 9.6;
	/** Held back on top of one chunk when a camera opens or runs dry, so one late upload does not stop the picture. */
	private static final double START = 2.8, RESUME = 1.3;
	/** Beyond these it plays a little faster until it is back at the start distance, or gives up and jumps. */
	private static final double HURRY = 4.3, JUMP = 13.8, HASTE = 1.25;
	private double chunk = LEAST;
	private double time;
	private boolean playing, hurrying, settling;
	private long lastNanos, jumps;

	/** How long the friend's chunks are. The next only comes once it is full, so that much more has to be in hand. */
	void pace(double seconds)
	{
		double next = Math.max(LEAST, Math.min(MOST, seconds));
		if (next == chunk)
		{
			return;
		}
		chunk = next;
		// Starts over at the new distance, as if the camera had just been opened.
		if (jumps > 0)
		{
			settling = true;
			playing = false;
		}
	}

	/** @param end how far this take reaches; @param after footage waiting in later takes; @param sealed no more will be added to this take */
	void tick(double end, double after, boolean sealed, long now)
	{
		double elapsed = lastNanos == 0 ? 0 : Math.min(1, Math.max(0, (now - lastNanos) / 1e9));
		lastNanos = now;
		double start = chunk + START;
		double ahead = end - time + after;
		if (!playing)
		{
			// The end of a sealed take is never topped up: play it out.
			if (!(sealed && end > time) && ahead < (jumps == 0 || settling ? start : chunk + RESUME))
			{
				return;
			}
			playing = true;
			if (jumps == 0)
			{
				jump(Math.max(0, end - start));
			}
			else if (settling && ahead >= start)
			{
				settling = false;
				jump(Math.min(end, time + ahead - start));
			}
			ahead = end - time + after;
		}
		if (ahead > chunk + JUMP && end - start > time)
		{
			jump(end - start);
			return;
		}
		hurrying = ahead > (hurrying ? start : chunk + HURRY);
		time += elapsed * (hurrying ? HASTE : 1);
		if (time >= end)
		{
			time = end;
			// With a later take ready the caller moves on without a pause.
			if (!sealed || after <= 0)
			{
				playing = false;
			}
		}
	}

	/** Moves to the start of the next take. */
	void next()
	{
		jump(0);
	}

	private void jump(double to)
	{
		time = to;
		jumps++;
	}

	double time()
	{
		return time;
	}

	boolean playing()
	{
		return playing;
	}

	/** Stopped to change how far behind it is. */
	boolean settling()
	{
		return settling;
	}

	long jumps()
	{
		return jumps;
	}
}
