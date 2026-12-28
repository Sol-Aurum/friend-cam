package friendcam.viewer;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ItemComposition;
import net.runelite.api.SpritePixels;

/** The game's own small pictures: icons, hitsplats and items. Client thread only; the pictures may be drawn anywhere. */
final class Sprites
{
	private static final int MAX = 1024;
	/** Hitsplat definitions among the game's settings. */
	private static final int HITSPLATS = 32;
	private static final int[] PLAIN = {-1, 0xffffff, -1};
	private static final long RETRY_NANOS = 1_000_000_000L;

	static final class Splat
	{
		/** Null when the game's can't be read. */
		BufferedImage image;
		Color text = Color.WHITE;
	}

	private final Client client;
	private final Map<Long, BufferedImage> images = new LinkedHashMap<Long, BufferedImage>(64, .75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<Long, BufferedImage> eldest)
		{
			return size() > MAX;
		}
	};
	private final Map<Integer, int[]> splats = new HashMap<>();
	private final Map<Long, Long> retry = new HashMap<>();

	Sprites(Client client)
	{
		this.client = client;
	}

	BufferedImage icon(int sprite, int frame)
	{
		if (sprite < 0 || sprite > 100_000 || frame < 0 || frame > 255)
		{
			return null;
		}
		return image((long) sprite << 8 | frame, () ->
		{
			IndexDataBase index = client.getIndexSprites();
			SpritePixels[] frames = index == null ? null : client.getSprites(index, sprite, 0);
			return frames == null || frame >= frames.length ? null : frames[frame];
		});
	}

	BufferedImage item(int id, int quantity)
	{
		if (id < 0 || quantity <= 0 || id >= client.getItemCount())
		{
			return null;
		}
		return image(1L << 62 | (long) id << 32 | quantity, () ->
		{
			ItemComposition item = client.getItemDefinition(id);
			return client.createItemSprite(id, quantity, 1, SpritePixels.DEFAULT_SHADOW_COLOR,
				item.isStackable() || quantity > 1 ? 1 : 0, false, 512);
		});
	}

	Splat splat(int type)
	{
		int[] look = splats.get(type);
		if (look == null)
		{
			look = PLAIN;
			try
			{
				IndexDataBase index = client.getIndexConfig();
				for (int id = type, hops = 0; index != null && id >= 0 && id <= 1000 && hops < 3; hops++)
				{
					byte[] bytes = index.loadData(HITSPLATS, id);
					if (bytes == null)
					{
						break;
					}
					look = Definitions.hitsplat(bytes);
					id = look[2];
				}
			}
			catch (RuntimeException unreadable)
			{
				look = PLAIN;
			}
			if (splats.size() < 256)
			{
				splats.put(type, look);
			}
		}
		Splat splat = new Splat();
		splat.image = icon(look[0], 0);
		splat.text = new Color(look[1]);
		return splat;
	}

	/** Retries sprites the client has not downloaded yet. */
	private BufferedImage image(long key, Supplier<SpritePixels> load)
	{
		BufferedImage image = images.get(key);
		long now = System.nanoTime();
		if (image != null || now - retry.getOrDefault(key, now - RETRY_NANOS) < RETRY_NANOS)
		{
			return image;
		}
		SpritePixels pixels = null;
		try
		{
			pixels = load.get();
		}
		catch (RuntimeException missing)
		{
			// Asked for again later.
		}
		if (pixels == null || pixels.getWidth() <= 0 || pixels.getHeight() <= 0)
		{
			if (retry.size() > MAX)
			{
				retry.clear();
			}
			retry.put(key, now);
			return null;
		}
		image = pixels.toBufferedImage();
		images.put(key, image);
		return image;
	}
}
