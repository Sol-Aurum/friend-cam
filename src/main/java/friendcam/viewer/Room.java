package friendcam.viewer;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** The window outside the game and the cameras in it. */
public class Room
{
	/** Six at Normal resolution drew at 25 to 30 fps on two cores. */
	public static final int MOST = 6;
	private static final int GAP = 2, HEADER = 22;
	private static final Color PANEL = new Color(27, 30, 37), LABEL = new Color(228, 231, 237),
		LIVE = new Color(226, 72, 72), OFF = new Color(90, 96, 107);

	/** A copy of the latest picture. The renderer reuses its own. */
	static final class Buffer
	{
		private BufferedImage image;
		boolean dim;

		void take(BufferedImage from)
		{
			if (from == null)
			{
				image = null;
				return;
			}
			if (image == null || image.getWidth() != from.getWidth() || image.getHeight() != from.getHeight())
			{
				image = new BufferedImage(from.getWidth(), from.getHeight(), BufferedImage.TYPE_INT_RGB);
			}
			int[] source = ((DataBufferInt) from.getRaster().getDataBuffer()).getData();
			System.arraycopy(source, 0, ((DataBufferInt) image.getRaster().getDataBuffer()).getData(), 0,
				source.length);
		}
	}

	private final LiveViewer.Frame memory;
	/** Who else could be watched, by name, and what opens them. */
	private final Supplier<Map<String, Runnable>> friends;
	/** Shared by all cameras, so more of them don't use more processor cores. */
	final ExecutorService worker = Executors.newSingleThreadExecutor(task ->
	{
		Thread thread = new Thread(task, "Friend Cam picture");
		thread.setDaemon(true);
		return thread;
	});
	// Swing thread.
	private final List<Tile> tiles = new ArrayList<>();
	private JFrame window;
	private Timer moved;
	private JPanel wall;
	private JLabel state;
	private JButton add, reset, back;
	/** The one that fills the window for now, or null. */
	private Tile large;
	private boolean hidden;

	public Room(LiveViewer.Frame memory, Supplier<Map<String, Runnable>> friends)
	{
		this.memory = memory;
		this.friends = friends;
	}

	public void close()
	{
		worker.shutdown();
	}

	/** From any thread. */
	Tile add(FloatingOverlay camera)
	{
		Tile tile = new Tile(camera);
		SwingUtilities.invokeLater(() ->
		{
			tile.build();
			tiles.add(tile);
			if (window == null)
			{
				open();
			}
			wall.add(tile.panel);
			large = null;
			arrange();
		});
		return tile;
	}

	private void remove(Tile tile)
	{
		if (!tiles.remove(tile))
		{
			return;
		}
		if (large == tile)
		{
			large = null;
		}
		if (tiles.isEmpty())
		{
			moved.stop();
			remember();
			window.dispose();
			window = null;
			return;
		}
		wall.remove(tile.panel);
		arrange();
	}

	private void open()
	{
		window = new JFrame("Friend Cam");
		window.setIconImage(memory.icon());
		window.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
		hidden = false;
		window.addWindowListener(new WindowAdapter()
		{
			@Override
			public void windowClosing(WindowEvent e)
			{
				for (Tile tile : new ArrayList<>(tiles))
				{
					tile.camera.closed();
				}
			}

			@Override
			public void windowIconified(WindowEvent e)
			{
				hide(true);
			}

			@Override
			public void windowDeiconified(WindowEvent e)
			{
				hide(false);
			}

			private void hide(boolean now)
			{
				hidden = now;
				arrange();
			}
		});
		wall = new JPanel(null)
		{
			@Override
			public void doLayout()
			{
				if (large != null)
				{
					large.panel.setBounds(0, 0, getWidth(), getHeight());
					return;
				}
				Rectangle[] places = places(tiles.size(), getWidth(), getHeight());
				for (int i = 0; i < places.length; i++)
				{
					tiles.get(i).panel.setBounds(places[i]);
				}
			}
		};
		wall.setBackground(Color.BLACK);
		wall.setPreferredSize(new Dimension(960, 540));
		state = new JLabel();
		state.putClientProperty("html.disable", true);
		state.setForeground(LABEL);
		add = new JButton("Add camera");
		add.addActionListener(e -> menu());
		reset = new JButton();
		reset.addActionListener(e -> tiles.get(0).camera.home());
		back = new JButton("Put back in game");
		back.addActionListener(e -> tiles.get(0).camera.putBack());
		JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0)), bar = new JPanel(new BorderLayout());
		buttons.setOpaque(false);
		for (JButton button : new JButton[]{add, reset, back})
		{
			buttons.add(button);
		}
		bar.setBackground(PANEL);
		bar.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 4));
		bar.add(state, BorderLayout.CENTER);
		bar.add(buttons, BorderLayout.EAST);
		window.add(wall, BorderLayout.CENTER);
		window.add(bar, BorderLayout.SOUTH);
		window.pack();
		window.setMinimumSize(new Dimension(420, 260));
		Rectangle last = memory.bounds();
		if (last != null && onScreen(last))
		{
			window.setBounds(last);
		}
		else
		{
			window.setLocationRelativeTo(null);
		}
		// Keeps keyboard focus in the game.
		window.setAutoRequestFocus(false);
		// Also saved while open: closing the game does not close this first.
		moved = new Timer(500, e -> remember());
		moved.setRepeats(false);
		window.addComponentListener(new ComponentAdapter()
		{
			@Override
			public void componentMoved(ComponentEvent e)
			{
				moved.restart();
			}

			@Override
			public void componentResized(ComponentEvent e)
			{
				moved.restart();
			}
		});
		window.setVisible(true);
	}

	private void remember()
	{
		if (window != null && !hidden)
		{
			memory.bounds(window.getBounds());
		}
	}

	/** After anything changed about which cameras there are, or which are in sight. */
	private void arrange()
	{
		if (window == null)
		{
			return;
		}
		boolean several = tiles.size() > 1;
		for (Tile tile : tiles)
		{
			boolean seen = large == null || large == tile;
			tile.panel.setVisible(seen);
			tile.header.setVisible(several);
			tile.camera.seen(seen && !hidden);
		}
		add.setEnabled(tiles.size() < MOST);
		add.setToolTipText(tiles.size() < MOST ? "Watch another friend in this window" : MOST + " cameras is the most");
		reset.setVisible(!several);
		back.setVisible(!several);
		describe();
		wall.revalidate();
		wall.repaint();
	}

	private void describe()
	{
		if (window == null || tiles.isEmpty())
		{
			return;
		}
		Tile first = tiles.get(0);
		boolean several = tiles.size() > 1;
		window.setTitle(several ? "Friend Cam" : first.title + " - Friend Cam");
		state.setText(!several ? first.text
			: large == null ? tiles.size() + " cameras. Double-click one to enlarge it."
				: "Double-click to see all " + tiles.size() + " cameras.");
		reset.setText(first.home);
	}

	private void menu()
	{
		JPopupMenu menu = new JPopupMenu();
		friends.get().forEach((name, open) ->
		{
			JMenuItem item = new JMenuItem();
			// The name comes from another client.
			item.putClientProperty("html.disable", true);
			item.setText(name);
			item.addActionListener(e -> open.run());
			menu.add(item);
		});
		if (menu.getComponentCount() == 0)
		{
			JMenuItem nobody = new JMenuItem("Nobody else is sharing");
			nobody.setEnabled(false);
			menu.add(nobody);
		}
		Dimension size = menu.getPreferredSize();
		menu.show(add, Math.min(0, add.getWidth() - size.width), -size.height);
	}

	/**
	 * Rows of cameras that fill the window, in the number of columns that shows the smallest of them largest. If they
	 * don't fill every row, the first has fewer and wider ones.
	 */
	static Rectangle[] places(int count, int width, int height)
	{
		Rectangle[] best = new Rectangle[0];
		double smallest = -1, all = -1;
		for (int columns = 1; columns <= count; columns++)
		{
			int rows = (count + columns - 1) / columns, first = count - (rows - 1) * columns;
			Rectangle[] places = new Rectangle[count];
			double least = Double.MAX_VALUE, sum = 0;
			for (int i = 0; i < count; i++)
			{
				int row = i < first ? 0 : 1 + (i - first) / columns, across = row == 0 ? first : columns,
					column = row == 0 ? i : (i - first) % columns;
				int x = (width + GAP) * column / across, y = (height + GAP) * row / rows;
				places[i] = new Rectangle(x, y, (width + GAP) * (column + 1) / across - GAP - x,
					(height + GAP) * (row + 1) / rows - GAP - y);
				double size = Raster.scale(Math.max(1, places[i].width),
					Math.max(1, places[i].height - (count > 1 ? HEADER : 0)));
				least = Math.min(least, size);
				sum += size;
			}
			// Ignore differences from rounding.
			if (least > smallest * 1.02 || least > smallest * .98 && sum > all)
			{
				best = places;
				smallest = least;
				all = sum;
			}
		}
		return best;
	}

	/** False when the monitor it was on is gone. */
	private static boolean onScreen(Rectangle window)
	{
		for (GraphicsDevice monitor : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
		{
			Rectangle seen = monitor.getDefaultConfiguration().getBounds().intersection(window);
			if (seen.width >= 100 && seen.height >= 60)
			{
				return true;
			}
		}
		return false;
	}

	/** One camera's place in the window. Its methods may be called from any thread. */
	class Tile
	{
		private final FloatingOverlay camera;
		private String title = "", text = "", home = "";
		private boolean live;
		private JPanel panel, header;
		private JLabel name;
		private JButton look;
		private Screen screen;

		private Tile(FloatingOverlay camera)
		{
			this.camera = camera;
		}

		void label(String title, String text)
		{
			SwingUtilities.invokeLater(() ->
			{
				this.title = title;
				this.text = text;
				name.setText(title + (text.isEmpty() ? "" : "  -  " + text));
				describe();
			});
		}

		void home(String text)
		{
			SwingUtilities.invokeLater(() ->
			{
				home = text;
				look.setText(text);
				describe();
			});
		}

		void repaint()
		{
			SwingUtilities.invokeLater(() -> screen.repaint());
		}

		void dispose()
		{
			SwingUtilities.invokeLater(() -> remove(this));
		}

		private void build()
		{
			screen = new Screen(this);
			name = new JLabel()
			{
				@Override
				protected void paintComponent(Graphics g)
				{
					super.paintComponent(g);
					g.setColor(live ? LIVE : OFF);
					((Graphics2D) g).setRenderingHint(RenderingHints.KEY_ANTIALIASING,
						RenderingHints.VALUE_ANTIALIAS_ON);
					g.fillOval(6, getHeight() / 2 - 4, 8, 8);
				}
			};
			name.putClientProperty("html.disable", true);
			name.setForeground(LABEL);
			name.setBorder(BorderFactory.createEmptyBorder(0, 20, 0, 4));
			look = small("");
			look.addActionListener(e -> camera.home());
			JButton close = small("X");
			close.setToolTipText("Close this camera");
			close.addActionListener(e -> camera.closed());
			JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
			buttons.setOpaque(false);
			buttons.add(look);
			buttons.add(close);
			header = new JPanel(new BorderLayout());
			header.setBackground(PANEL);
			header.add(name, BorderLayout.CENTER);
			header.add(buttons, BorderLayout.EAST);
			header.setPreferredSize(new Dimension(0, HEADER));
			panel = new JPanel(new BorderLayout());
			panel.add(header, BorderLayout.NORTH);
			panel.add(screen, BorderLayout.CENTER);
		}

		private JButton small(String text)
		{
			JButton button = new JButton(text);
			button.setForeground(LABEL);
			button.setContentAreaFilled(false);
			button.setFocusable(false);
			button.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 8));
			return button;
		}
	}

	private final class Screen extends JComponent
	{
		private final Buffer buffer = new Buffer();
		private final Tile tile;
		private int x, y;

		Screen(Tile tile)
		{
			this.tile = tile;
			FloatingOverlay camera = tile.camera;
			MouseAdapter mouse = new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent e)
				{
					at(e);
				}

				@Override
				public void mouseDragged(MouseEvent e)
				{
					float scale = 1 / Raster.scale(Math.max(1, getWidth()), Math.max(1, getHeight()));
					camera.orbit((e.getX() - x) * scale, (e.getY() - y) * scale, e.isShiftDown());
					at(e);
				}

				@Override
				public void mouseWheelMoved(MouseWheelEvent e)
				{
					camera.zoom(e.getWheelRotation());
				}

				@Override
				public void mouseReleased(MouseEvent e)
				{
					camera.remember();
				}

				@Override
				public void mouseClicked(MouseEvent e)
				{
					if (e.getButton() != MouseEvent.BUTTON1 || e.getClickCount() != 2 || tiles.size() < 2)
					{
						return;
					}
					large = large == null ? tile : null;
					arrange();
				}

				private void at(MouseEvent e)
				{
					x = e.getX();
					y = e.getY();
				}
			};
			addMouseListener(mouse);
			addMouseMotionListener(mouse);
			addMouseWheelListener(mouse);
		}

		@Override
		protected void paintComponent(Graphics graphics)
		{
			Graphics2D g = (Graphics2D) graphics;
			FloatingOverlay camera = tile.camera;
			AffineTransform zoom = g.getTransform();
			// With several cameras, don't draw more pixels than are shown.
			camera.shape(getWidth(), getHeight(), tiles.size() < 2 ? Integer.MAX_VALUE
				: (int) (getWidth() * zoom.getScaleX() * getHeight() * zoom.getScaleY()));
			String notice = camera.copy(buffer);
			boolean live = camera.live();
			if (live != tile.live)
			{
				tile.live = live;
				tile.name.repaint();
			}
			g.setColor(Color.BLACK);
			g.fillRect(0, 0, getWidth(), getHeight());
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			if (buffer.image != null)
			{
				g.drawImage(buffer.image, 0, 0, getWidth(), getHeight(), null);
			}
			if (buffer.dim)
			{
				g.setColor(FloatingOverlay.DIM);
				g.fillRect(0, 0, getWidth(), getHeight());
			}
			g.setColor(LABEL);
			g.drawString(notice, (getWidth() - g.getFontMetrics().stringWidth(notice)) / 2, getHeight() / 2);
		}
	}
}
