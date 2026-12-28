package friendcam.viewer;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import net.runelite.client.ui.FontManager;

/** What is written over one frame. Gathered on the client thread, drawn on the worker, as if the picture had 704 x 396 pixels. */
final class Hud
{
	private static final Color PANEL = new Color(20, 22, 27, 190), SHADOW = new Color(0, 0, 0, 200);
	private static final Color HEALTHY = new Color(0, 200, 0), HURT = new Color(200, 0, 0);
	private static final Color[] STATS = {new Color(226, 72, 72), new Color(110, 200, 255), new Color(230, 190, 70),
			new Color(120, 210, 120)};
	private static final String[] NAMES = {"HP", "Prayer", "Run", "Spec"};
	/** Where the game puts the second, third and fourth hitsplat of the same moment. */
	private static final int[] SPLAT_X = {0, 0, -15, 15}, SPLAT_Y = {0, -20, -10, -10};
	/** Which of the worn slots goes in each of the panel's three columns and five rows. */
	private static final int[] WORN = {-1, 0, -1, 1, 2, 13, 3, 4, 5, -1, 7, -1, 9, 10, 12};
	private static final int SLOT = 34, ROW = 30;
	private static final float ITEMS = .8f;
	private static final int STAT = 78, STRIP = 24, EDGE = 6, GAP = 4;

	private static final class Head
	{
		float x, y, ground, top;
		int[] state;
		final List<BufferedImage> icons = new ArrayList<>();
		final List<Sprites.Splat> splats = new ArrayList<>();
		final List<Footage.Hit> hits = new ArrayList<>();
	}

	private final Sprites sprites;
	private final List<Head> heads = new ArrayList<>();
	private final Picture picture;
	private int[] stats;
	private int shown;
	private BufferedImage[] inventory, equipment;

	Hud(Sprites sprites, Picture picture)
	{
		this.sprites = sprites;
		this.picture = picture;
	}

	void stats(Footage.State now)
	{
		for (int i = 0; i < NAMES.length; i++)
		{
			if (picture.stat(i))
			{
				shown++;
			}
		}
		if (now != null && now.at.length > 0 && shown > 0)
		{
			stats = now.at;
		}
	}

	void items(Footage.State carried, Footage.State worn)
	{
		if (picture.inventory != null)
		{
			inventory = items(carried);
		}
		if (picture.equipment != null)
		{
			equipment = items(worn);
		}
	}

	private BufferedImage[] items(Footage.State now)
	{
		if (now == null || now.at.length == 0)
		{
			return null;
		}
		BufferedImage[] items = new BufferedImage[now.at.length / 2];
		for (int i = 0; i < items.length; i++)
		{
			items[i] = sprites.item(now.at[i * 2], now.at[i * 2 + 1]);
		}
		return items;
	}

	void head(Actors.Figure figure, float tall, double time)
	{
		Footage.State state = Footage.at(figure.actor.heads, time);
		Head head = new Head();
		List<Footage.Hit> hits = figure.actor.hits;
		for (int i = Footage.floor(hits, time); i >= 0 && hits.get(i).t > time - 3 && head.hits.size() < 4; i--)
		{
			if (hits.get(i).end <= time)
			{
				continue;
			}
			head.hits.add(0, hits.get(i));
			head.splats.add(0, sprites.splat(hits.get(i).type));
		}
		if (state != null)
		{
			for (int i = 2; i < 6; i += 2)
			{
				BufferedImage icon = sprites.icon(state.at[i], state.at[i + 1]);
				if (icon != null)
				{
					head.icons.add(icon);
				}
			}
		}
		boolean bar = state != null && state.at[0] >= 0 && state.at[1] > 0;
		if (!bar && head.icons.isEmpty() && head.hits.isEmpty())
		{
			return;
		}
		head.state = bar ? state.at : null;
		head.x = figure.instance.x * 128;
		head.y = figure.instance.y * 128;
		head.ground = figure.instance.height;
		head.top = tall;
		heads.add(head);
	}

	void draw(BufferedImage image, Raster raster)
	{
		if (heads.isEmpty() && stats == null && inventory == null && equipment == null)
		{
			return;
		}
		Graphics2D g = image.createGraphics();
		int w = image.getWidth(), h = image.getHeight();
		// Text scales with the number of pixels, not the shape.
		float scale = (float) Math.sqrt((double) w * h / (Raster.WIDTH * Raster.HEIGHT));
		AffineTransform pixels = g.getTransform();
		g.scale(scale, scale);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setFont(FontManager.getRunescapeSmallFont());
		for (Head head : heads)
		{
			head(g, raster, scale, head);
		}
		g.setTransform(pixels);
		scale = fit(scale * picture.overlaySize, w, h);
		g.scale(scale, scale);
		panels(g, w / scale, h / scale);
		g.dispose();
	}

	private static void head(Graphics2D g, Raster raster, float scale, Head head)
	{
		float[] top = raster.project(head.x, head.y, head.ground + head.top + 15),
			middle = raster.project(head.x, head.y, head.ground + head.top / 2);
		if (top[2] > 0)
		{
			int x = Math.round(top[0] / scale), y = Math.round(top[1] / scale);
			if (head.state != null)
			{
				int full = 30,
					left = Math.max(head.state[0] > 0 ? 1 : 0, Math.min(full, full * head.state[0] / head.state[1]));
				g.setColor(HURT);
				g.fillRect(x - full / 2, y - 3, full, 5);
				g.setColor(HEALTHY);
				g.fillRect(x - full / 2, y - 3, left, 5);
				y -= 7;
			}
			for (BufferedImage icon : head.icons)
			{
				y -= icon.getHeight() + 1;
				g.drawImage(icon, x - icon.getWidth() / 2, y, null);
			}
		}
		if (middle[2] <= 0)
		{
			return;
		}
		int x = Math.round(middle[0] / scale), y = Math.round(middle[1] / scale);
		for (int i = 0; i < head.hits.size(); i++)
		{
			Sprites.Splat splat = head.splats.get(i);
			int amount = head.hits.get(i).amount, sx = x + SPLAT_X[i], sy = y + SPLAT_Y[i];
			if (splat.image != null)
			{
				g.drawImage(splat.image, sx - splat.image.getWidth() / 2, sy - splat.image.getHeight() / 2, null);
			}
			else
			{
				g.setColor(amount == 0 ? new Color(40, 90, 190) : HURT);
				g.fillOval(sx - 11, sy - 11, 22, 22);
			}
			String text = Integer.toString(amount);
			text(g, text, sx - g.getFontMetrics().stringWidth(text) / 2, sy + 5, splat.text);
		}
	}

	private static void text(Graphics2D g, String text, int x, int y, Color color)
	{
		g.setColor(SHADOW);
		g.drawString(text, x + 1, y + 1);
		g.setColor(color);
		g.drawString(text, x, y);
	}

	private static float wide(int columns)
	{
		return (columns * SLOT + 8) * ITEMS;
	}

	private static float tall(int rows)
	{
		return (rows * ROW + 8) * ITEMS;
	}

	private int strip()
	{
		return shown * STAT + 4;
	}

	/** How far the items in a corner reach in from the side: the inventory if it is there, or else the equipment. */
	private float beside(Picture.Corner corner)
	{
		return inventory != null && picture.inventory == corner ? wide(4)
			: equipment != null && picture.equipment == corner ? wide(3) : 0;
	}

	/** Whether these are above or below the stats, on the same side. */
	private boolean facing(BufferedImage[] items, Picture.Corner corner)
	{
		return items != null && corner.right == picture.statsAt.right && corner.bottom != picture.statsAt.bottom;
	}

	/** The wanted size, or the largest at which nothing covers anything else. */
	private float fit(float wanted, float w, float h)
	{
		float scale = Math.min(wanted, Math.min(w / across(), h / down(false)));
		if (stats == null)
		{
			return scale;
		}
		// The stats may pass above or below what is in the corners on the other side, if they reach that far.
		Picture.Corner at = picture.statsAt;
		float opposite = 0;
		if (inventory != null && picture.inventory.right != at.right)
		{
			opposite = wide(4);
		}
		else if (equipment != null && picture.equipment.right != at.right)
		{
			opposite = wide(3);
		}
		float items = beside(at), reach = 2 * EDGE + items + (items > 0 ? GAP : 0) + strip() + GAP + opposite;
		return reach * scale <= w ? scale : Math.min(scale, Math.max(w / reach, h / down(true)));
	}

	/** The room everything needs next to each other. */
	private float across()
	{
		float most = 1;
		for (boolean bottom : new boolean[]{false, true})
		{
			float row = 2 * EDGE;
			for (Picture.Corner corner : Picture.Corner.values())
			{
				if (corner.bottom != bottom)
				{
					continue;
				}
				float items = beside(corner);
				row += items + (items > 0 ? GAP : 0);
				if (stats != null && picture.statsAt == corner)
				{
					row += strip() + GAP;
				}
			}
			most = Math.max(most, row);
		}
		return most;
	}

	/** Under or over the stats, when those reach across to the other side or not. */
	private float down(boolean reaching)
	{
		float most = 1;
		for (boolean right : new boolean[]{false, true})
		{
			float column = 2 * EDGE;
			if (stats != null && (right == picture.statsAt.right
				? facing(inventory, picture.inventory) || facing(equipment, picture.equipment)
				: reaching))
			{
				column += STRIP + GAP;
			}
			if (inventory != null && picture.inventory.right == right)
			{
				column += tall(7) + GAP;
			}
			if (equipment != null && picture.equipment.right == right)
			{
				column += tall(5) + GAP;
			}
			most = Math.max(most, column);
		}
		return most;
	}

	/** The inventory sits in its corner, the equipment beyond it if they share one, and the stats along the edge beside them. */
	private void panels(Graphics2D g, float width, float height)
	{
		if (inventory != null)
		{
			grid(g, picture.inventory, width, height, 0, 4, 28, null, inventory);
		}
		if (equipment != null)
		{
			float past = inventory != null && picture.inventory == picture.equipment ? tall(7) + GAP : 0;
			grid(g, picture.equipment, width, height, past, 3, WORN.length, WORN, equipment);
		}
		if (stats == null)
		{
			return;
		}
		Picture.Corner at = picture.statsAt;
		float items = beside(at), in = EDGE + items + (items > 0 ? GAP : 0);
		Graphics2D strip = (Graphics2D) g.create();
		strip.translate(at.right ? width - in - strip() : in, at.bottom ? height - EDGE - STRIP : EDGE);
		stats(strip);
		strip.dispose();
	}

	private void stats(Graphics2D g)
	{
		String[] values = {stats[0] + "/" + stats[1], stats[2] + "/" + stats[3], stats[4] + "%", stats[5] + "%"};
		int[] full = {stats[1], stats[3], 100, 100}, now = {stats[0], stats[2], stats[4], stats[5]};
		int bar = STAT - 8, x = 4;
		g.setColor(PANEL);
		g.fillRect(0, 0, strip(), STRIP);
		for (int i = 0; i < NAMES.length; i++)
		{
			if (!picture.stat(i))
			{
				continue;
			}
			text(g, NAMES[i], x, 14, STATS[i]);
			text(g, values[i], x + bar - g.getFontMetrics().stringWidth(values[i]), 14, Color.WHITE);
			g.setColor(SHADOW);
			g.fillRect(x, 18, bar, 3);
			g.setColor(STATS[i]);
			g.fillRect(x, 18, full[i] <= 0 ? 0 : (int) Math.max(0, Math.min(bar, (long) bar * now[i] / full[i])), 3);
			x += STAT;
		}
	}

	private static void grid(Graphics2D on, Picture.Corner at, float width, float height, float past, int columns,
		int slots, int[] order, BufferedImage[] items)
	{
		int rows = slots / columns;
		Graphics2D g = (Graphics2D) on.create();
		g.translate(at.right ? width - EDGE - wide(columns) : EDGE,
			at.bottom ? height - EDGE - past - tall(rows) : EDGE + past);
		g.scale(ITEMS, ITEMS);
		g.setColor(PANEL);
		g.fillRect(0, 0, columns * SLOT + 8, rows * ROW + 8);
		for (int i = 0; i < slots; i++)
		{
			int slot = order == null ? i : order[i];
			BufferedImage item = slot < 0 ? null : items[slot];
			if (item != null)
			{
				g.drawImage(item, 4 + i % columns * SLOT, 4 + i / columns * ROW, null);
			}
		}
		g.dispose();
	}
}
