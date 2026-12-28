package friendcam.capture;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/** Holds what the capture sees until it is cut into a chunk. */
public final class ChunkWriter
{
	/** All that is ever sent. A row of any other type is dropped here. */
	private static final Set<String> SENT = Set.of(RowTypes.SCENE, RowTypes.REGION, RowTypes.GROUND, RowTypes.MAP,
		RowTypes.LIFECYCLE, RowTypes.PRESENCE, RowTypes.APPEARANCE, RowTypes.POSITION,
		RowTypes.POSES, RowTypes.MOTION, RowTypes.BOAT, RowTypes.OBJECT, "osrs.npc_variant",
		"osrs.ground_items", "osrs.projectile", "osrs.graphics", "friendcam.end",
		RowTypes.HEADS, RowTypes.HIT, RowTypes.VIEW, RowTypes.STATS, RowTypes.INVENTORY, RowTypes.EQUIPMENT);
	private static final int MAX_WAITING = 100_000;
	private final Gson gson;
	private List<JsonObject> rows = new ArrayList<>();
	private double seconds;

	public ChunkWriter(Gson gson)
	{
		this.gson = gson;
	}

	public void open(JsonObject header)
	{
		rows.add(header);
	}

	/** False when nobody has cut a chunk for so long that the take has to end. */
	public boolean enqueue(JsonObject row, boolean control)
	{
		seconds = row.get("elapsed_s").getAsDouble();
		if (!SENT.contains(row.get("type").getAsString()))
		{
			return true;
		}
		if (rows.size() >= MAX_WAITING && !control)
		{
			return false;
		}
		rows.add(row);
		return true;
	}

	/** Takes everything since the last cut, and says how long the next one will be, in seconds. Call between game ticks, so a scene is never split across two chunks. */
	public List<JsonObject> cut(double next)
	{
		List<JsonObject> cut = rows;
		rows = new ArrayList<>();
		if (!cut.isEmpty())
		{
			// Advances the viewer's clock when nothing else happened.
			JsonObject time = new JsonObject();
			time.addProperty("type", "friendcam.time");
			time.addProperty("elapsed_s", seconds);
			time.addProperty("next_s", next);
			cut.add(time);
		}
		return cut;
	}

	/** Turns a cut into bytes, off the client thread. */
	public byte[] pack(List<JsonObject> cut)
	{
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (GZIPOutputStream zip = new GZIPOutputStream(bytes))
		{
			for (JsonObject row : cut)
			{
				zip.write((gson.toJson(row) + "\n").getBytes(StandardCharsets.UTF_8));
			}
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
		return bytes.toByteArray();
	}
}
