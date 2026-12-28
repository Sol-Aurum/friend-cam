package friendcam.viewer;

import java.awt.Dimension;
import java.awt.Rectangle;
import org.junit.Test;
import static org.junit.Assert.*;

public class RoomTest
{
	/** How many cameras each row has. */
	private static String rows(int count, int width, int height)
	{
		StringBuilder rows = new StringBuilder();
		int y = -1, across = 0;
		for (Rectangle place : Room.places(count, width, height))
		{
			if (place.y != y && across > 0)
			{
				rows.append(across).append(' ');
				across = 0;
			}
			y = place.y;
			across++;
		}
		return rows.append(across).toString();
	}

	@Test
	public void camerasAreAsLargeAsTheyCanBe()
	{
		assertEquals("1", rows(1, 1600, 900));
		assertEquals("1 2", rows(3, 1600, 900));
		assertEquals("2 2", rows(4, 1600, 900));
		assertEquals("2 3", rows(5, 1600, 900));
		assertEquals("3 3", rows(6, 1600, 900));
		assertEquals("a wide window has one row", "4", rows(4, 2400, 400));
		assertEquals("a tall one has one column", "1 1 1", rows(3, 500, 1000));
	}

	@Test
	public void camerasFillTheWindowWithoutOverlapping()
	{
		for (int count = 1; count <= Room.MOST; count++)
		{
			for (int width : new int[]{421, 960, 1919})
			{
				for (int height : new int[]{230, 541, 1083})
				{
					String what = count + " in " + width + "x" + height;
					Rectangle[] places = Room.places(count, width, height);
					assertEquals(what, count, places.length);
					Rectangle window = new Rectangle(width, height), all = new Rectangle(places[0]);
					long filled = 0;
					for (int i = 0; i < count; i++)
					{
						assertTrue(what, places[i].width > 0 && places[i].height > 0 && window.contains(places[i]));
						for (int j = 0; j < i; j++)
						{
							assertFalse(what, places[i].intersects(places[j]));
						}
						all.add(places[i]);
						filled += (long) places[i].width * places[i].height;
					}
					assertEquals(what, window, all);
					// All but the lines between them.
					assertTrue(what, filled >= (long) width * height - 2L * count * (width + height));
				}
			}
		}
	}

	@Test
	public void aSmallPlaceIsNotDrawnLargerThanItIs()
	{
		Picture picture = new Picture(Picture.Resolution.HIGH, Picture.Distance.NORMAL, 50);
		assertEquals(new Dimension(1280, 720), picture.size(new Dimension(640, 360), Integer.MAX_VALUE));
		assertEquals(new Dimension(640, 360), picture.size(new Dimension(640, 360), 640 * 360));
		assertEquals(new Dimension(1280, 720), picture.size(new Dimension(1920, 1080), 1920 * 1080));
		assertEquals("never a blur", new Dimension(320, 180), picture.size(new Dimension(160, 90), 160 * 90));
	}
}
