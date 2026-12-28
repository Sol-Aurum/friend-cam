package friendcam;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.util.List;
import java.util.function.Supplier;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Stays on the game screen for as long as someone watches the player. Deliberately without a setting to hide it. */
final class WatchedSign extends Overlay
{
	private static final Color BACK = new Color(27, 30, 37, 220), LIVE = new Color(226, 72, 72);
	private static final int HEIGHT = 22, DOT = 8, PAD = 7;
	private final Supplier<List<String>> watchers;

	WatchedSign(Supplier<List<String>> watchers)
	{
		this.watchers = watchers;
		setPosition(OverlayPosition.TOP_LEFT);
	}

	static String text(List<String> names)
	{
		return names.isEmpty() ? "" : names.size() == 1 ? names.get(0) + " is watching you"
			: names.size() + " friends are watching you";
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		String text = text(watchers.get());
		if (text.isEmpty())
		{
			return null;
		}
		FontMetrics font = g.getFontMetrics();
		int width = PAD * 3 + DOT + font.stringWidth(text);
		g.setColor(BACK);
		g.fillRect(0, 0, width, HEIGHT);
		g.setColor(LIVE);
		g.fillOval(PAD, (HEIGHT - DOT) / 2, DOT, DOT);
		g.setColor(Color.WHITE);
		g.drawString(text, PAD * 2 + DOT, (HEIGHT - font.getHeight()) / 2 + font.getAscent());
		return new Dimension(width, HEIGHT);
	}
}
