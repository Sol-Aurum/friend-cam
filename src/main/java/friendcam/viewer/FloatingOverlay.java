// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.viewer;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.util.function.Supplier;
import net.runelite.client.input.MouseListener;
import net.runelite.client.input.MouseWheelListener;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Draws completed frames over the game. Mouse gestures belong to whichever surface received the press. */
final class FloatingOverlay extends Overlay implements MouseListener, MouseWheelListener
{
	private static final int HEADER = 26, BAR = 28, GRIP = 16;
	private static final Color PANEL = new Color(27, 30, 37), EDGE = new Color(90, 96, 107);
	private static final Color GOLD = new Color(255, 182, 89), LABEL = new Color(228, 231, 237),
		LIVE = new Color(226, 72, 72);
	private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);
	private final Supplier<Dimension> canvas;
	private final Runnable onClose;
	private String title = "", state = "";
	private final Rectangle bounds = new Rectangle();
	private BufferedImage image;
	private long opening;
	private boolean open, playing;
	private String notice = "";
	/** Why the picture has stopped, or empty. The last frame stays, dimmed, so it doesn't look live. */
	private String trouble = "";
	static final Color DIM = new Color(0, 0, 0, 160);
	private Point location, pointer, start;
	private Rectangle initial;
	private int width, height, pressed, clicks;
	/** The part of the window that shows the picture. */
	private volatile Dimension shape = new Dimension();
	private Action drag;
	private volatile Viewpoint camera = Viewpoint.HOME;
	/** Whether to look the way the friend does, until the camera is moved. */
	private boolean friendView, following;

	private final LiveViewer.Frame frame;
	/** The camera's own window, while it is out of the game. */
	private Room.Tile out;
	private final Room room;
	/** Whether anybody can see it: another camera may be enlarged, or the window minimised. */
	private volatile boolean seen = true;
	private volatile int pixels = Integer.MAX_VALUE;

	private enum Action
	{
		MOVE, RESIZE, ORBIT, OUT, RESET, CLOSE, BLOCK
	}

	FloatingOverlay(Supplier<Dimension> canvas, LiveViewer.Frame frame, Room room, Runnable onClose)
	{
		this.room = room;
		this.frame = frame;
		this.canvas = canvas;
		this.onClose = onClose;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		setPriority(Overlay.PRIORITY_HIGHEST);
		setMovable(false);
	}

	Viewpoint camera()
	{
		return camera;
	}

	Dimension shape()
	{
		return shape;
	}

	/** The most pixels it can use. */
	int pixels()
	{
		return pixels;
	}

	boolean seen()
	{
		return seen;
	}

	void seen(boolean seen)
	{
		this.seen = seen;
	}

	synchronized boolean live()
	{
		return playing && trouble.isEmpty();
	}

	void shape(int width, int height, int pixels)
	{
		if (shape.width != width || shape.height != height)
		{
			shape = new Dimension(width, height);
		}
		this.pixels = pixels;
	}

	synchronized long open()
	{
		close();
		open = true;
		camera = Viewpoint.saved(frame.view());
		following = friendView;
		Rectangle last = frame.window();
		if (last != null)
		{
			location = last.getLocation();
			width = last.width;
			height = last.height;
		}
		notice = "Connecting...";
		if (frame.out())
		{
			popOut();
		}
		return opening;
	}

	synchronized void popOut()
	{
		if (out != null || !open)
		{
			return;
		}
		bounds.setBounds(0, 0, 0, 0);
		out = room.add(this);
		out.label(title, state);
		out.home(home(friendView));
	}

	/** Buttons on the camera's own window. */
	synchronized void putBack()
	{
		if (out == null)
		{
			return;
		}
		out.dispose();
		out = null;
		seen = true;
		frame.out(false);
	}

	void closed()
	{
		onClose.run();
	}

	synchronized void orbit(float dx, float dy, boolean pan)
	{
		move(camera.drag(dx, dy, pan));
	}

	synchronized void zoom(int steps)
	{
		move(camera.zoom(steps));
		remember();
	}

	synchronized void home()
	{
		move(Viewpoint.HOME);
		// In friend's view this resumes following, and leaves the saved free view alone.
		if (friendView)
		{
			following = true;
		}
		else
		{
			remember();
		}
	}

	/** The reset button's label. */
	private static String home(boolean friendView)
	{
		return friendView ? "Follow friend" : "Reset view";
	}

	private void move(Viewpoint to)
	{
		camera = to;
		following = false;
	}

	/** Saves the player's own view, never the friend's. */
	synchronized void remember()
	{
		if (!following)
		{
			frame.view(camera.save());
		}
	}

	/** The camera to draw with now, given where the friend's is, if that is known. */
	synchronized Viewpoint camera(boolean friendView, Viewpoint friends)
	{
		if (friendView != this.friendView)
		{
			following = this.friendView = friendView;
			if (out != null)
			{
				out.home(home(friendView));
			}
		}
		if (following && friends != null && !friends.same(camera))
		{
			camera = friends;
		}
		return camera;
	}

	/** Copies the picture, so scaling it to a big window never holds up the game. Returns the text to show over it. */
	synchronized String copy(Room.Buffer to)
	{
		to.take(image);
		to.dim = !trouble.isEmpty();
		return trouble.isEmpty() ? notice : trouble;
	}

	synchronized void close()
	{
		if (out != null)
		{
			out.dispose();
		}
		out = null;
		opening++;
		open = false;
		image = null;
		bounds.setBounds(0, 0, 0, 0);
		drag = null;
	}

	/** Who is on screen, and the line under the picture. */
	synchronized void label(String title, String state)
	{
		if (out != null && !(title.equals(this.title) && state.equals(this.state)))
		{
			out.label(title, state);
		}
		this.title = title;
		this.state = state;
	}

	synchronized void trouble(String why)
	{
		if (why.equals(trouble))
		{
			return;
		}
		trouble = why;
		if (out != null)
		{
			out.repaint();
		}
	}

	synchronized void update(boolean running)
	{
		playing = running;
	}

	/** Swap only between paints. The renderer can reuse the returned buffer immediately. */
	synchronized BufferedImage display(long token, BufferedImage rendered, String message)
	{
		if (!open || token != opening)
		{
			return null;
		}
		BufferedImage previous = image;
		image = rendered;
		notice = message;
		if (out != null)
		{
			out.repaint();
		}
		return previous;
	}

	private void layout()
	{
		Dimension size = canvas.get();
		int bars = HEADER + BAR, fits = Math.min(size.width, (size.height - bars) * 16 / 9);
		int w = width > 0 ? Math.min(size.width, width) : Math.min(fits, Math.max(300, Math.min(640, size.width / 2)));
		int h = Math.min(size.height, height > 0 ? height : w * 9 / 16 + bars);
		if (w < 190 || h < bars + 60)
		{
			bounds.setBounds(0, 0, 0, 0);
			return;
		}
		int x = location == null ? 12 : location.x, y = location == null ? 40 : location.y;
		bounds.setBounds(Math.max(0, Math.min(size.width - w, x)), Math.max(0, Math.min(size.height - h, y)), w, h);
		shape(w, h - bars, Integer.MAX_VALUE);
	}

	@Override
	public synchronized Dimension render(Graphics2D graphics)
	{
		if (!open || out != null)
		{
			return null;
		}
		layout();
		if (bounds.isEmpty())
		{
			return null;
		}
		// RuneLite translates the graphics to the overlay's previous location.
		Graphics2D g = (Graphics2D) graphics.create(bounds.x - getBounds().x, bounds.y - getBounds().y, bounds.width,
			bounds.height);
		try
		{
			paint(g);
		}
		finally
		{
			g.dispose();
		}
		getBounds().setLocation(bounds.x, bounds.y);
		return bounds.getSize();
	}

	private void paint(Graphics2D g)
	{
		int w = bounds.width, h = bounds.height;
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setFont(FONT);
		g.setColor(PANEL);
		g.fillRect(0, 0, w, h);
		if (image != null)
		{
			g.drawImage(image, 0, HEADER, w, h - BAR - HEADER, null);
		}
		if (!trouble.isEmpty())
		{
			g.setColor(DIM);
			g.fillRect(0, HEADER, w, h - BAR - HEADER);
		}
		String text = trouble.isEmpty() ? notice : trouble;
		if (!text.isEmpty())
		{
			g.setColor(LABEL);
			g.drawString(text, Math.max(8, (w - g.getFontMetrics().stringWidth(text)) / 2), h / 2);
		}
		g.setColor(EDGE);
		g.drawRect(0, 0, w - 1, h - 1);
		g.setColor(live() ? LIVE : EDGE);
		g.fillOval(10, 9, 8, 8);
		g.setColor(LABEL);
		String name = title;
		while (name.length() > 1 && g.getFontMetrics().stringWidth(name) > w - 212)
		{
			name = name.substring(0, name.length() - 1);
		}
		g.drawString(name, 25, 18);
		g.setColor(hover(Action.OUT) ? GOLD : LABEL);
		g.drawString("Pop out", w - 178, 18);
		g.setColor(hover(Action.RESET) ? GOLD : LABEL);
		g.drawString(home(friendView), w - 109, 18);
		g.setColor(hover(Action.CLOSE) ? GOLD : LABEL);
		g.drawLine(w - 18, 9, w - 10, 17);
		g.drawLine(w - 18, 17, w - 10, 9);
		g.setColor(LABEL);
		g.drawString(state, 10, h - 11);
		g.setColor(hover(Action.RESIZE) ? GOLD : EDGE);
		g.drawLine(w - 14, h - 4, w - 4, h - 14);
		g.drawLine(w - 8, h - 4, w - 4, h - 8);
	}

	private boolean hover(Action target)
	{
		return pointer != null && hit(pointer) == target;
	}

	private Action hit(Point p)
	{
		if (!open || out != null || !bounds.contains(p))
		{
			return null;
		}
		int x = p.x - bounds.x, y = p.y - bounds.y;
		if (y < HEADER)
		{
			return x >= bounds.width - 28 ? Action.CLOSE
				: x >= bounds.width - 114 ? Action.RESET
					: x >= bounds.width - 184 ? Action.OUT : Action.MOVE;
		}
		if (y >= bounds.height - BAR)
		{
			if (x >= bounds.width - GRIP && y >= bounds.height - GRIP)
			{
				return Action.RESIZE;
			}
			return Action.MOVE;
		}
		return Action.ORBIT;
	}

	@Override
	public synchronized MouseEvent mousePressed(MouseEvent event)
	{
		int button = event.getButton();
		int mask = 1 << button;
		clicks &= ~mask;
		if (pressed == button)
		{
			// A release outside the client can be lost.
			pressed = 0;
			drag = null;
		}
		pointer = event.getPoint();
		Action action = hit(pointer);
		if (action == null)
		{
			return event;
		}
		event.consume();
		clicks |= mask;
		if (pressed == 0)
		{
			pressed = button;
			start = pointer;
			initial = new Rectangle(bounds);
			drag = button == MouseEvent.BUTTON1 ? action
				: button == MouseEvent.BUTTON2 && action == Action.ORBIT ? Action.ORBIT : Action.BLOCK;
			if (event.isAltDown() && button == MouseEvent.BUTTON1)
			{
				drag = Action.MOVE;
			}
		}
		return event;
	}

	@Override
	public synchronized MouseEvent mouseDragged(MouseEvent event)
	{
		Point last = pointer;
		pointer = event.getPoint();
		if (pressed == 0)
		{
			return event;
		}
		event.consume();
		if (drag == null || bounds.isEmpty())
		{
			return event;
		}
		int dx = pointer.x - start.x, dy = pointer.y - start.y;
		switch (drag)
		{
			case MOVE:
				location = new Point(initial.x + dx, initial.y + dy);
				break;
			case RESIZE:
				width = Math.max(240, initial.width + dx);
				height = Math.max(HEADER + BAR + 100, initial.height + dy);
				location = initial.getLocation();
				break;
			case ORBIT:
				if (last != null)
				{
					float scale = 1 / Raster.scale(shape.width, shape.height);
					orbit((pointer.x - last.x) * scale, (pointer.y - last.y) * scale, event.isShiftDown());
				}
				break;
			default:
				break;
		}
		return event;
	}

	@Override
	public synchronized MouseEvent mouseReleased(MouseEvent event)
	{
		pointer = event.getPoint();
		if ((clicks & (1 << event.getButton())) != 0)
		{
			event.consume();
		}
		if (pressed == event.getButton())
		{
			pressed = 0;
			Action released = drag;
			drag = null;
			if (released == Action.ORBIT)
			{
				remember();
			}
			else if ((released == Action.MOVE || released == Action.RESIZE) && location != null)
			{
				layout();
				frame.window(new Rectangle(bounds));
			}
			if (released != null && released == hit(pointer))
			{
				switch (released)
				{
					case RESET:
						home();
						break;
					case CLOSE:
						onClose.run();
						break;
					case OUT:
						popOut();
						frame.out(true);
						break;
					default:
						break;
				}
			}
		}
		return event;
	}

	@Override
	public synchronized MouseEvent mouseClicked(MouseEvent event)
	{
		int mask = 1 << event.getButton();
		if ((clicks & mask) != 0)
		{
			event.consume();
			clicks &= ~mask;
			if (event.getButton() == MouseEvent.BUTTON2 && event.getClickCount() == 2
				&& hit(event.getPoint()) == Action.ORBIT)
			{
				home();
			}
		}
		return event;
	}

	@Override
	public synchronized MouseWheelEvent mouseWheelMoved(MouseWheelEvent event)
	{
		Action action = hit(event.getPoint());
		if (action != null)
		{
			event.consume();
			if (action == Action.ORBIT)
			{
				zoom(event.getWheelRotation());
			}
		}
		return event;
	}

	@Override
	public synchronized MouseEvent mouseMoved(MouseEvent e)
	{
		pointer = e.getPoint();
		return e;
	}

	@Override
	public MouseEvent mouseEntered(MouseEvent e)
	{
		return mouseMoved(e);
	}

	@Override
	public synchronized MouseEvent mouseExited(MouseEvent e)
	{
		pointer = null;
		return e;
	}
}
