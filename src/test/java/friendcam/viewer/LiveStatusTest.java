package friendcam.viewer;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class LiveStatusTest
{
	@Test
	public void theWindowExplainsAMissingPicture() throws Exception
	{
		long[] now = {5_000_000_000L};
		Client client = mock(Client.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getRealDimensions()).thenReturn(new Dimension(765, 503));
		OverlayManager overlays = mock(OverlayManager.class);
		LiveViewer viewer = new LiveViewer(client, overlays, mock(MouseManager.class), "Bob",
			mock(LiveViewer.Frame.class), mock(Room.class),
			() -> new Picture(Picture.Resolution.NORMAL, Picture.Distance.NORMAL, 50), () -> { }, () -> now[0]);
		ArgumentCaptor<Overlay> captor = ArgumentCaptor.forClass(Overlay.class);
		verify(overlays).add(captor.capture());
		FloatingOverlay window = (FloatingOverlay) captor.getValue();
		assertEquals("Starting camera...", text(window));
		viewer.trouble("Can't reach the relay, retrying...");
		viewer.tick();
		assertEquals("Can't reach the relay, retrying...", text(window));
		viewer.trouble("");
		viewer.tick();
		assertEquals("Starting camera...", text(window));
		now[0] += 31_000_000_000L;
		viewer.tick();
		assertEquals("Bob's connection is slow...", text(window));
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		viewer.tick();
		assertEquals("Log in to keep watching", text(window));
		viewer.close();
	}

	@Test
	public void takesDoNotPileUpWhileLoggedOut() throws Exception
	{
		Client client = mock(Client.class);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		LiveViewer viewer = new LiveViewer(client, mock(OverlayManager.class), mock(MouseManager.class), "Bob",
			mock(LiveViewer.Frame.class), mock(Room.class),
			() -> new Picture(Picture.Resolution.NORMAL, Picture.Distance.NORMAL, 50), () -> { }, System::nanoTime);
		for (int take = 1; take <= 20; take++)
		{
			viewer.chunk(take, java.util.List.of(), true);
			viewer.tick();
		}
		java.lang.reflect.Field takes = LiveViewer.class.getDeclaredField("takes");
		takes.setAccessible(true);
		assertEquals(LiveViewer.MAX_TAKES, ((java.util.Collection<?>) takes.get(viewer)).size());
		viewer.close();
	}

	@Test
	public void theLastFrameIsDimmed() throws Exception
	{
		FloatingOverlay window = new FloatingOverlay(() -> new Dimension(765, 503), mock(LiveViewer.Frame.class), null,
			() -> { });
		BufferedImage frame = new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = frame.createGraphics();
		g.setColor(new Color(90, 200, 90));
		g.fillRect(0, 0, 704, 396);
		g.dispose();
		window.display(window.open(), frame, "");
		window.label("Bob", "Not live");
		assertEquals(200, green(window), 2);
		window.trouble("Bob went offline");
		assertTrue(green(window) < 100);
		window.trouble("");
		assertEquals(200, green(window), 2);
	}

	private static int green(FloatingOverlay window) throws Exception
	{
		BufferedImage image = new BufferedImage(765, 503, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		window.render(g);
		g.dispose();
		ImageIO.write(image, "png", new File("build/window-" + (text(window).isEmpty() ? "live" : "stopped") + ".png"));
		return image.getRGB(60, 80) >> 8 & 255;
	}

	private static String text(FloatingOverlay window)
	{
		return window.copy(new Room.Buffer());
	}
}
