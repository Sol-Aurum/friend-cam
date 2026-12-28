package friendcam;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.runelite.client.input.MouseListener;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Says who just started sharing their camera, with a button to watch them, for a few seconds. */
final class LivePopup extends Overlay implements MouseListener
{
	/** Shown this long. Too fresh to click for a moment, as it may appear right under the pointer. */
	static final long SHOWN_NANOS = 15_000_000_000L, FRESH_NANOS = 500_000_000L;
	/** Someone back within this time only lost their connection, or changed worlds. */
	static final long BACK_NANOS = 60_000_000_000L;
	private static final int MOST = 3, ROW = 26, PAD = 7, DOT = 8, GAP = 3, CLOSE = 20;
	private static final Color BACK = new Color(27, 30, 37, 235), LIVE = new Color(226, 72, 72),
		BUTTON = new Color(62, 104, 72);
	private static final String WATCH = "Watch";

	private static final class Row
	{
		final Relay.Member friend;
		final long since;
		/** Within the popup, once drawn. */
		Rectangle watch, close;

		Row(Relay.Member friend, long since)
		{
			this.friend = friend;
			this.since = since;
		}
	}

	private final Consumer<Relay.Member> onWatch;
	private final LongSupplier nanos;
	private final List<Row> rows = new ArrayList<>();
	/** When each friend was last seen sharing, or null before the group's first answer. */
	private Map<String, Long> seen;
	private long updated;

	LivePopup(Consumer<Relay.Member> onWatch, LongSupplier nanos)
	{
		this.onWatch = onWatch;
		this.nanos = nanos;
		setPosition(OverlayPosition.TOP_CENTER);
	}

	/** For another group. Those already sharing when it is joined are no news. */
	synchronized void reset()
	{
		seen = null;
		rows.clear();
	}

	/** Takes in who is in the group now. Nothing pops up for those being watched, or when switched off. */
	synchronized void update(List<Relay.Member> members, Set<String> watching, boolean on)
	{
		long now = nanos.getAsLong();
		// After a long silence from the relay there is no telling who just started, either.
		boolean first = seen == null || now - updated > BACK_NANOS;
		updated = now;
		Map<String, Long> before = first ? new HashMap<>() : seen;
		seen = new HashMap<>();
		before.forEach((name, when) ->
		{
			if (now - when < BACK_NANOS)
			{
				seen.put(name, when);
			}
		});
		rows.removeIf(row -> !on || watching.contains(row.friend.id)
			|| members.stream().noneMatch(m -> m.id.equals(row.friend.id) && live(m)));
		for (Relay.Member member : members)
		{
			if (!member.card.sharing)
			{
				// Switched off on purpose, so on again is news.
				seen.remove(member.card.name);
			}
			if (live(member) && seen.put(member.card.name, now) == null && !first && on
				&& !watching.contains(member.id))
			{
				rows.add(new Row(member, now));
			}
		}
		while (rows.size() > MOST)
		{
			rows.remove(0);
		}
	}

	private static boolean live(Relay.Member member)
	{
		return member.card.sharing && !member.card.note.equals(Relay.Card.LOGGED_OUT);
	}

	private static String text(Row row)
	{
		return row.friend.card.name + " is sharing their camera";
	}

	/** Who it is showing. */
	synchronized List<String> names()
	{
		expire();
		List<String> names = new ArrayList<>();
		for (Row row : rows)
		{
			names.add(row.friend.card.name);
		}
		return names;
	}

	private void expire()
	{
		long now = nanos.getAsLong();
		rows.removeIf(row -> now - row.since >= SHOWN_NANOS);
	}

	@Override
	public synchronized Dimension render(Graphics2D g)
	{
		expire();
		if (rows.isEmpty())
		{
			return null;
		}
		FontMetrics font = g.getFontMetrics();
		int text = 0, button = font.stringWidth(WATCH) + PAD * 2;
		for (Row row : rows)
		{
			text = Math.max(text, font.stringWidth(text(row)));
		}
		int width = PAD * 4 + DOT + text + button + CLOSE, y = 0;
		int line = (ROW - font.getHeight()) / 2 + font.getAscent();
		for (Row row : rows)
		{
			row.watch = new Rectangle(width - CLOSE - PAD - button, y + 3, button, ROW - 6);
			row.close = new Rectangle(width - CLOSE - PAD / 2, y, CLOSE + PAD / 2, ROW);
			g.setColor(BACK);
			g.fillRect(0, y, width, ROW);
			g.setColor(LIVE);
			g.fillOval(PAD, y + (ROW - DOT) / 2, DOT, DOT);
			g.setColor(Color.WHITE);
			g.drawString(text(row), PAD * 2 + DOT, y + line);
			g.setColor(BUTTON);
			g.fillRect(row.watch.x, row.watch.y, row.watch.width, row.watch.height);
			g.setColor(Color.WHITE);
			g.drawString(WATCH, row.watch.x + PAD, y + line);
			int x = row.close.x + (row.close.width - DOT) / 2, top = y + (ROW - DOT) / 2;
			g.drawLine(x, top, x + DOT, top + DOT);
			g.drawLine(x, top + DOT, x + DOT, top);
			y += ROW + GAP;
		}
		return new Dimension(width, y - GAP);
	}

	@Override
	public MouseEvent mousePressed(MouseEvent event)
	{
		Relay.Member chosen = null;
		synchronized (this)
		{
			expire();
			// Alt is for moving overlays.
			if (event.getButton() != MouseEvent.BUTTON1 || event.isAltDown() || event.isConsumed() || rows.isEmpty())
			{
				return event;
			}
			Point at = new Point(event.getX() - getBounds().x, event.getY() - getBounds().y);
			long now = nanos.getAsLong();
			Row hit = null;
			for (Row row : rows)
			{
				if (row.watch != null && now - row.since >= FRESH_NANOS
					&& (row.watch.contains(at) || row.close.contains(at)))
				{
					hit = row;
				}
			}
			if (hit == null)
			{
				return event;
			}
			event.consume();
			rows.remove(hit);
			if (hit.watch.contains(at))
			{
				chosen = hit.friend;
			}
		}
		if (chosen != null)
		{
			onWatch.accept(chosen);
		}
		return event;
	}

	@Override
	public MouseEvent mouseClicked(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseReleased(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseEntered(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseExited(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseDragged(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseMoved(MouseEvent event)
	{
		return event;
	}
}
