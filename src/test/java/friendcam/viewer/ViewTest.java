package friendcam.viewer;

import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Where the camera looks, and what is kept of it. */
public class ViewTest
{
	private static final String HEADER = "{\"type\":\"friendcam.header\",\"format\":\"friendcam/2\",\"game\":\"osrs\"}\n";
	private final LiveViewer.Frame kept = mock(LiveViewer.Frame.class);

	private FloatingOverlay open()
	{
		FloatingOverlay window = new FloatingOverlay(() -> new Dimension(1000, 700), kept, null, () -> { });
		window.display(window.open(), new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB), "");
		paint(window);
		return window;
	}

	private static Rectangle paint(FloatingOverlay window)
	{
		Dimension size = window.render(new BufferedImage(1000, 700, BufferedImage.TYPE_INT_RGB).createGraphics());
		return new Rectangle(window.getBounds().getLocation(), size);
	}

	private static void drag(FloatingOverlay window, int x, int y, int dx, int dy)
	{
		Canvas source = new Canvas();
		window.mousePressed(new MouseEvent(source, MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false, MouseEvent.BUTTON1));
		window.mouseDragged(
			new MouseEvent(source, MouseEvent.MOUSE_DRAGGED, 0, 0, x + dx, y + dy, 0, false, MouseEvent.NOBUTTON));
		window.mouseReleased(
			new MouseEvent(source, MouseEvent.MOUSE_RELEASED, 0, 0, x + dx, y + dy, 1, false, MouseEvent.BUTTON1));
	}

	@Test
	public void theWindowOpensWhereItWasLeft()
	{
		when(kept.window()).thenReturn(new Rectangle(300, 100, 400, 279));
		when(kept.view()).thenReturn("1500,300,2000");
		FloatingOverlay window = open();
		assertEquals(new Rectangle(300, 100, 400, 279), paint(window));
		assertEquals("1500,300,2000", window.camera().save());
		drag(window, 340, 110, 50, 20);
		verify(kept).window(new Rectangle(350, 120, 400, 279));
		verify(kept, never()).view(anyString());
		paint(window);
		drag(window, 500, 250, 40, 10);
		verify(kept).view(window.camera().save());
		assertNotEquals("1500,300,2000", window.camera().save());
	}

	@Test
	public void theWindowTakesAnyShape()
	{
		FloatingOverlay window = open();
		Rectangle first = paint(window);
		drag(window, first.x + first.width - 3, first.y + first.height - 3, 200, -100);
		Rectangle wide = new Rectangle(first.x, first.y, first.width + 200, first.height - 100);
		assertEquals(wide, paint(window));
		verify(kept).window(wide);
		assertEquals(new Dimension(wide.width, wide.height - 54), window.shape());
		drag(window, wide.x + wide.width - 3, wide.y + wide.height - 3, 5000, 5000);
		assertEquals("as large as the game", new Dimension(1000, 700), paint(window).getSize());
	}

	@Test
	public void movingTheCameraLeavesTheFriendsViewUntilReset()
	{
		FloatingOverlay window = open();
		Viewpoint friends = Viewpoint.of(700, 200, 1500);
		assertSame(friends, window.camera(true, friends));
		assertSame("no new camera while it stands still", friends, window.camera(true, Viewpoint.of(700, 200, 1500)));
		window.zoom(1);
		Viewpoint own = window.camera();
		assertSame(own, window.camera(true, friends));
		String mine = own.save();
		verify(kept).view(mine);
		window.home();
		assertSame(friends, window.camera(true, friends));
		verify(kept, never()).view(Viewpoint.HOME.save());
		verify(kept, never()).view(friends.save());
		assertSame("the free camera stays where it was", friends, window.camera(false, null));
	}

	@Test
	public void nonsenseSettingsAreIgnored()
	{
		for (String text : new String[]{null, "", "1,2", "a,b,c", "1,2,9999999999"})
		{
			assertSame(Viewpoint.HOME, Viewpoint.saved(text));
		}
		assertEquals("5,500,4800", Viewpoint.saved("5,9999,99999").save());
	}

	@Test
	public void theFriendsCameraTurnsTheShortWay() throws Exception
	{
		Footage r = Rows
			.read(HEADER + "{\"type\":\"friendcam.view\",\"elapsed_s\":0,\"payload\":{\"at\":[2000,200,1000]}}\n"
				+ "{\"type\":\"friendcam.view\",\"elapsed_s\":5,\"payload\":{\"at\":[48,300,1000]}}");
		assertEquals("it stood still at first", 2000, r.viewAt(4).yaw, .01);
		assertEquals(0, r.viewAt(4.95).yaw % 2048, .5);
		assertEquals(250, r.viewAt(4.95).pitch, .5);
		assertEquals(48, r.viewAt(6).yaw, .01);
	}

	@Test
	public void emptySpritesAreSkipped()
	{
		net.runelite.api.Client client = mock(net.runelite.api.Client.class);
		when(client.getIndexSprites()).thenReturn(mock(net.runelite.api.IndexDataBase.class));
		when(client.getSprites(any(), anyInt(), anyInt()))
			.thenReturn(new net.runelite.api.SpritePixels[]{mock(net.runelite.api.SpritePixels.class)});
		assertNull(new Sprites(client).icon(439, 0));
	}

	@Test
	public void hitsplatsPointToTheirVariants()
	{
		assertArrayEquals(new int[]{1358, 0xffffff, -1},
			Definitions.hitsplat(new byte[]{8, 0, 37, 49, 0, 5, 5, 78, 9, 0, 50, 13, 0, 1, 0}));
		assertEquals(26, Definitions.hitsplat(new byte[]{9, 0, 50, 18, 39, -4, -1, -1, 0, 26, 1, 0, 26, 0, 26, 0})[2]);
	}

	@Test
	public void brokenNumbersFromAFriendAreHarmless() throws Exception
	{
		Footage r = Rows.read(HEADER
			+ "{\"type\":\"friendcam.heads\",\"elapsed_s\":0,\"payload\":{\"heads\":[[\"player\",-5,-5,99999999,-7,439,9000]]}}\n"
			+ "{\"type\":\"friendcam.hit\",\"elapsed_s\":0,\"payload\":{\"on\":\"player\",\"type\":-9,\"amount\":-1,\"for\":1e9}}");
		Footage.Actor actor = r.scenes.get(0).actors.get("player");
		assertEquals(3, actor.hits.get(0).end, 0);
		Sprites sprites = new Sprites(mock(net.runelite.api.Client.class));
		assertNull(sprites.icon(99999999, -7));
		assertNull(sprites.icon(439, 9000));
		assertNull(sprites.item(-5, 1));
		assertNull(sprites.splat(-9).image);
		for (String at : new String[]{"[1,2]", "[1,2,3,4,5,6,7]"})
		{
			try
			{
				Rows.read(HEADER + "{\"type\":\"friendcam.stats\",\"elapsed_s\":0,\"payload\":{\"at\":" + at + "}}");
				fail(at);
			}
			catch (RuntimeException | java.io.IOException expected)
			{
			}
		}
	}
}
