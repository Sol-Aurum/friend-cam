package friendcam;

import com.google.gson.Gson;
import friendcam.capture.Camera;
import friendcam.viewer.LiveViewer;
import friendcam.viewer.Picture;
import friendcam.viewer.Room;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Four minutes of a walking player, filmed by the camera, cut, packed, unpacked and shown in the window. */
public class CameraToWindowTest
{
	private static final class Sent
	{
		long take;
		int number;
		boolean last;
		byte[] bytes;
		double at;
	}

	@Test
	public void fourMinutesOfWalkingReachTheWindow() throws Exception
	{
		walk(tick -> 8);
	}

	@Test
	public void theQuickestPaceReachesTheWindowToo() throws Exception
	{
		walk(tick -> 2);
	}

	/** The viewer is never told: it reads the pace from what arrives. */
	@Test
	public void thePaceMayChangeOnTheWay() throws Exception
	{
		Set<String> said = walk(tick -> tick < 100 ? 8 : tick < 200 ? 2 : 4);
		assertEquals("said once it was running", Set.of("", "Changing delay..."), said);
	}

	/** What the window said while it should have been playing. */
	private Set<String> walk(java.util.function.IntUnaryOperator pace) throws Exception
	{
		double[] now = {100};
		Gson gson = new Gson();
		Client host = mock(Client.class);
		Player player = mock(Player.class);
		WorldView view = mock(WorldView.class);
		IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
		when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
		doReturn(empty).when(view).npcs();
		doReturn(empty).when(view).players();
		when(host.getTopLevelWorldView()).thenReturn(view);
		when(host.getLocalPlayer()).thenReturn(player);
		when(host.getGameState()).thenReturn(GameState.LOGGED_IN);
		List<Sent> sent = new ArrayList<>();
		Camera camera = new Camera(host, gson, (writer, take, number, rows, last) ->
		{
			Sent s = new Sent();
			s.take = take;
			s.number = number;
			s.last = last;
			s.bytes = writer.pack(rows);
			s.at = now[0];
			sent.add(s);
		}, () -> (long) (now[0] * 1e9));

		Client friend = mock(Client.class);
		when(friend.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(friend.getCanvasWidth()).thenReturn(765);
		when(friend.getCanvasHeight()).thenReturn(503);
		OverlayManager overlays = mock(OverlayManager.class);
		LiveViewer viewer = new LiveViewer(friend, overlays, mock(MouseManager.class), "Zezima",
			mock(LiveViewer.Frame.class), new Room(null, null),
			() -> new Picture(Picture.Resolution.HIGH, Picture.Distance.FAR, 50), () -> { }, () -> (long) (now[0] * 1e9));
		ArgumentCaptor<Overlay> window = ArgumentCaptor.forClass(Overlay.class);
		verify(overlays).add(window.capture());

		java.lang.reflect.Field trouble = window.getValue().getClass().getDeclaredField("trouble");
		trouble.setAccessible(true);
		Set<String> said = new HashSet<>();
		int delivered = 0, stalls = 0;
		Set<Long> takes = new HashSet<>();
		BufferedImage picture = null;
		for (int tick = 0; tick < 400; tick++)
		{
			when(player.getWorldLocation()).thenReturn(new WorldPoint(3200 + tick / 10, 3200, 0));
			camera.every(pace.applyAsInt(tick));
			camera.gameTick(true);
			for (int frame = 0; frame < 30; frame++)
			{
				now[0] += .02;
				camera.clientTick();
				// A slow upload and the wait for the next poll.
				while (delivered < sent.size() && sent.get(delivered).at + 1.5 <= now[0])
				{
					Sent s = sent.get(delivered++);
					takes.add(s.take);
					viewer.chunk(s.take, Relay.unpack(s.bytes), s.last);
				}
				viewer.tick();
				if (tick > 40)
				{
					said.add((String) trouble.get(window.getValue()));
				}
			}
			// Let the picture worker keep up with the faked clock.
			TimeUnit.MILLISECONDS.sleep(1);
			picture = paint(window.getValue());
			if (tick > 40 && !playing(picture))
			{
				stalls++;
			}
		}
		camera.stop("done");
		assertTrue(playing(picture));
		viewer.trouble("Zezima went offline");
		viewer.tick();
		assertTrue("what is in hand plays on", playing(paint(window.getValue())));
		for (int frame = 0; frame < 500; frame++)
		{
			now[0] += .02;
			viewer.tick();
		}
		assertFalse(playing(paint(window.getValue())));
		viewer.close();
		File out = new File("build/window.png");
		ImageIO.write(picture, "png", out);
		assertEquals("a second take began after three minutes", 2, takes.size());
		assertEquals("one take was closed when the next began", 2, sent.stream().filter(s -> s.last).count());
		assertTrue("a take must fit in the relay's 200 chunks", sent.stream().allMatch(c -> c.number < 200));
		assertTrue("stalls: " + stalls, stalls < 5);
		verify(overlays).remove(any(Overlay.class));
		return said;
	}

	private static BufferedImage paint(Overlay window)
	{
		BufferedImage picture = new BufferedImage(765, 503, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = picture.createGraphics();
		assertNotNull(window.render(g));
		g.dispose();
		return picture;
	}

	/** The light in the title bar is red while the picture runs. */
	private static boolean playing(BufferedImage window)
	{
		int rgb = window.getRGB(14, 13);
		return (rgb >> 16 & 255) > 180 && (rgb & 255) < 120;
	}
}
