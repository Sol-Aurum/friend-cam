// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.capture;

import com.google.gson.JsonObject;
import java.util.function.LongSupplier;

/** The clock of one take, and the shape of its rows. */
public final class TakeClock
{
	/** Raise it when older versions could not show the picture. */
	public static final String FORMAT = "friendcam/4";
	public static final String GAME = "osrs";

	/** Current coordinate space; the header retains the initial dimension. */
	public String dimension;
	private long startedNanos;
	private final double maxSeconds;
	private double lastRowTime;
	private LongSupplier nanos = System::nanoTime;

	public TakeClock(String dimension, double maxSeconds)
	{
		this.dimension = dimension;
		this.maxSeconds = maxSeconds;
		this.startedNanos = System.nanoTime();
	}

	/** Tests supply the time. */
	void source(LongSupplier nanos)
	{
		this.nanos = nanos;
	}

	public void rebase()
	{
		startedNanos = nanos.getAsLong();
	}

	public double time()
	{
		double seconds = (nanos.getAsLong() - startedNanos) / 1_000_000_000.0;
		seconds = Math.max(0, Math.min(maxSeconds, seconds));
		return Math.round(seconds * 10000.0) / 10000.0;
	}

	public JsonObject row(String type, double t, JsonObject payload, String user)
	{
		// A row emitted after its callback sampled the time must not go back in time.
		t = Math.max(lastRowTime, Math.max(0, Math.min(maxSeconds, t)));
		lastRowTime = t;
		JsonObject row = new JsonObject();
		row.addProperty("type", type);
		row.addProperty("user_id", user);
		row.addProperty("elapsed_s", t);
		row.add("payload", payload);
		return row;
	}
}
