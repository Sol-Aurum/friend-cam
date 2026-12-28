package friendcam.viewer;

import java.awt.Dimension;

/** How the picture is drawn, and what is drawn over it. */
public final class Picture
{
	public enum Resolution
	{
		LOW("Low (480 x 270)", 480), NORMAL("Normal (704 x 396)", 704), HIGH("High (1280 x 720)", 1280),
		FULL("Full HD (1920 x 1080)", 1920);

		private final String label;
		private final int width;

		Resolution(String label, int width)
		{
			this.label = label;
			this.width = width;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	/** In blocks of eight tiles around the player: one; two, or three when zoomed out; five. */
	public enum Distance
	{
		NEAR("Near"), NORMAL("Normal"), FAR("Far");

		private final String label;

		Distance(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	/** 117 HD's defaults (DefaultSkyColor.java, copyright (c) 2021, 117, BSD 2-Clause). */
	public enum Sky
	{
		BLACK("Old School Black", 0), BLUE("117 HD Blue", 0xb9d6ff), TAN("2008 HD Tan", 0xc8c0a9);

		private final String label;
		final int color;

		Sky(String label, int color)
		{
			this.label = label;
			this.color = color;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	public enum View
	{
		FREE("Free"), FRIEND("Friend's view");

		private final String label;

		View(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	/** Where something is kept in the picture. */
	public enum Corner
	{
		TOP_LEFT("Top left", false, false), TOP_RIGHT("Top right", true, false),
		BOTTOM_LEFT("Bottom left", false, true), BOTTOM_RIGHT("Bottom right", true, true);

		private final String label;
		final boolean right, bottom;

		Corner(String label, boolean right, boolean bottom)
		{
			this.label = label;
			this.right = right;
			this.bottom = bottom;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private static final int LEAST = 320 * 180;
	private final int width;
	final int fps;
	final Distance distance;
	Sky sky = Sky.BLACK;
	View view = View.FREE;
	boolean combat;
	/** Of the stats, inventory and equipment; 1 is usual. */
	float overlaySize = 1;
	/** Which of hitpoints, prayer, run energy and special attack. */
	private boolean[] stats = new boolean[4];
	Corner statsAt = Corner.TOP_LEFT;
	/** Null when not shown. */
	Corner inventory, equipment;

	public Picture(Resolution resolution, Distance distance, int fps)
	{
		width = resolution.width;
		this.distance = distance;
		this.fps = Math.max(1, Math.min(50, fps));
	}

	/** As many pixels as the resolution has, or fewer if there is no use for them, in the shape of the window. */
	Dimension size(Dimension window, int most)
	{
		double wide = window.width <= 0 || window.height <= 0 ? 16 / 9.0
			: Math.max(.1, Math.min(10, (double) window.width / window.height));
		double pixels = Math.min(width * width * 9 / 16.0, Math.max(LEAST, most));
		return new Dimension((int) Math.round(Math.sqrt(pixels * wide)), (int) Math.round(Math.sqrt(pixels / wide)));
	}

	public Picture sky(Sky sky, View view)
	{
		this.sky = sky;
		this.view = view;
		return this;
	}

	public Picture combat(boolean shown)
	{
		combat = shown;
		return this;
	}

	public Picture overlaySize(int percent)
	{
		overlaySize = Math.max(50, Math.min(300, percent)) / 100f;
		return this;
	}

	public Picture stats(Corner at, boolean hitpoints, boolean prayer, boolean run, boolean special)
	{
		statsAt = at;
		stats = new boolean[]{hitpoints, prayer, run, special};
		return this;
	}

	/** Null hides them. */
	public Picture items(Corner inventory, Corner equipment)
	{
		this.inventory = inventory;
		this.equipment = equipment;
		return this;
	}

	boolean stat(int which)
	{
		return stats[which];
	}
}
