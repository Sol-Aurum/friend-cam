package friendcam;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class LivePopupTest
{
	private final long[] now = {1};
	private final List<String> watched = new ArrayList<>();
	private final LivePopup popup = new LivePopup(friend -> watched.add(friend.card.name), () -> now[0]);

	private static Relay.Member friend(String name, boolean sharing, String note)
	{
		Relay.Member member = new Relay.Member();
		member.id = "id" + name;
		member.card = new Relay.Card();
		member.card.name = name;
		member.card.sharing = sharing;
		member.card.note = note;
		return member;
	}

	private String after(double seconds, Relay.Member... members)
	{
		now[0] += (long) (seconds * 1e9);
		popup.update(List.of(members), Set.of(), true);
		return String.join(" ", popup.names());
	}

	@Test
	public void onlyWhoStartsIsNews()
	{
		Relay.Member bob = friend("Bob", true, ""), ann = friend("Ann", false, "");
		assertEquals("already sharing", "", after(0, bob, ann));
		ann.card.sharing = true;
		assertEquals("Ann", after(4, bob, ann));
		assertEquals("still there", "Ann", after(10, bob, ann));
		assertEquals("timed out", "", after(6, bob, ann));
		assertEquals("a lost connection", "", after(30));
		assertEquals("", after(4, bob, ann));
		after(40);
		assertEquals("", after(40));
		assertEquals("Bob Ann", after(4, bob, ann));
		ann.card.sharing = false;
		assertEquals("changed their mind", "Bob", after(4, bob, ann));
		ann.card.sharing = true;
		assertEquals("and back", "Bob Ann", after(4, bob, ann));
		assertEquals("the relay was gone for long", "", after(100, bob, ann, friend("Cat", true, "")));
	}

	@Test
	public void loggingInCountsAndPausingDoesNot()
	{
		Relay.Member bob = friend("Bob", true, Relay.Card.LOGGED_OUT);
		assertEquals("", after(0, bob));
		bob.card.note = "";
		assertEquals("Bob", after(4, bob));
		bob.card.note = "on a PvP world";
		after(40, bob);
		after(40, bob);
		bob.card.note = "";
		assertEquals("", after(40, bob));
	}

	@Test
	public void notForThoseOnScreenNorWhenSwitchedOff()
	{
		after(0);
		Relay.Member bob = friend("Bob", true, ""), ann = friend("Ann", true, "");
		popup.update(List.of(bob), Set.of("idBob"), true);
		assertEquals(List.of(), popup.names());
		popup.update(List.of(bob, ann), Set.of(), false);
		assertEquals(List.of(), popup.names());
	}

	private boolean press(int x, int y)
	{
		MouseEvent event = new MouseEvent(new java.awt.Canvas(), MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false,
			MouseEvent.BUTTON1);
		popup.mousePressed(event);
		return event.isConsumed();
	}

	private Dimension draw()
	{
		Graphics2D g = new BufferedImage(600, 100, BufferedImage.TYPE_INT_ARGB).createGraphics();
		Dimension size = popup.render(g);
		g.dispose();
		if (size != null)
		{
			popup.getBounds().setBounds(100, 40, size.width, size.height);
		}
		return size;
	}

	@Test
	public void theButtonsWorkWhereTheyAreDrawn()
	{
		after(0);
		assertNull(draw());
		assertEquals("Bob Ann", after(1, friend("Bob", true, ""), friend("Ann", true, "")));
		Dimension size = draw();
		Point watch = new Point(100 + size.width - 45, 40 + 13), close = new Point(100 + size.width - 10, 40 + 13);
		assertFalse("it only just appeared", press(watch.x, watch.y));
		now[0] += 600_000_000L;
		assertFalse("the text is not a button", press(110, 53));
		assertFalse("nor is the game around it", press(watch.x, 20));
		assertTrue(press(watch.x, watch.y));
		assertEquals(List.of("Bob"), watched);
		assertEquals(List.of("Ann"), popup.names());
		draw();
		assertTrue(press(close.x, close.y));
		assertEquals(List.of("Bob"), watched);
		assertNull(draw());
		assertFalse("gone", press(watch.x, watch.y));
	}
}
