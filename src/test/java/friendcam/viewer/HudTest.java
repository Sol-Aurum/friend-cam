package friendcam.viewer;

import friendcam.viewer.Picture.Corner;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class HudTest
{
	private static Footage.State empty(int slots)
	{
		int[] at = new int[slots * 2];
		Arrays.fill(at, -1);
		return new Footage.State(0, at);
	}

	/** How many pixels have one layer of panel, and how many have two. */
	private static int[] paint(Corner stats, Corner inventory, Corner equipment, int size, int w, int h)
	{
		Picture picture = new Picture(Picture.Resolution.NORMAL, Picture.Distance.NORMAL, 50)
			.stats(stats == null ? Corner.TOP_LEFT : stats, stats != null, false, false, stats != null)
			.items(inventory, equipment).overlaySize(size);
		Hud hud = new Hud(new Sprites(mock(net.runelite.api.Client.class)), picture);
		if (stats != null)
		{
			hud.stats(new Footage.State(0, new int[]{0, 0, 0, 0, 0, 0}));
		}
		hud.items(empty(28), empty(14));
		BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = image.createGraphics();
		g.setColor(java.awt.Color.WHITE);
		g.fillRect(0, 0, w, h);
		hud.draw(image, new Raster(w, h));
		int once = 0, twice = 0;
		for (int y = 0; y < h; y++)
		{
			for (int x = 0; x < w; x++)
			{
				int blue = image.getRGB(x, y) & 255, red = image.getRGB(x, y) >> 16 & 255;
				if (Math.abs(red - 80) < 4 && Math.abs(blue - 85) < 4)
				{
					once++;
				}
				else if (Math.abs(red - 35) < 4 && Math.abs(blue - 42) < 4)
				{
					twice++;
				}
			}
		}
		return new int[]{once, twice};
	}

	@Test
	public void nothingEverCoversAnythingElse()
	{
		int[][] shapes = {{704, 396}, {1050, 260}, {330, 845}, {528, 528}};
		for (Corner stats : Corner.values())
		{
			for (Corner inventory : Corner.values())
			{
				for (Corner equipment : Corner.values())
				{
					for (int[] shape : shapes)
					{
						for (int size : new int[]{100, 300})
						{
							int[] painted = paint(stats, inventory, equipment, size, shape[0], shape[1]);
							String what = stats + " " + inventory + " " + equipment + " " + Arrays.toString(shape) + " "
								+ size;
							assertTrue(what, painted[0] > 8000);
							// The edges of two neighbours may blend into the same pixels.
							assertTrue(what + ": " + painted[1], painted[1] < 40);
						}
					}
				}
			}
		}
	}

	@Test
	public void sizeAndSwitchesWork()
	{
		int usual = paint(null, Corner.TOP_LEFT, null, 100, 704, 396)[0],
			larger = paint(null, Corner.TOP_LEFT, null, 150, 704, 396)[0];
		assertEquals(2.25, (double) larger / usual, .05);
		assertTrue(paint(null, Corner.TOP_LEFT, null, 50, 704, 396)[0] < usual / 3);
		int gear = paint(null, null, Corner.TOP_LEFT, 100, 704, 396)[0];
		assertEquals(usual + gear, paint(null, Corner.TOP_LEFT, Corner.TOP_LEFT, 100, 704, 396)[0], 900);
	}
}
