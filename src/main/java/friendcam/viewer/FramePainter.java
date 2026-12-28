// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.viewer;

import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import net.runelite.api.Client;

/** Draws for one open window. Only one frame may be in flight, so a slow render cannot queue stale poses. */
final class FramePainter
{
	private final FloatingScene scene;
	private final FloatingOverlay overlay;
	private final Executor worker;
	private final long token;
	private volatile boolean busy;
	private volatile RuntimeException failure;
	private Viewpoint lastCamera;
	private double lastTime = -1;
	private long nextRefresh, nextFrame;
	private volatile long jumps;
	/** Leaves half the processors to the game. */
	private static final int BANDS = Math.max(1, Math.min(6, (ForkJoinPool.getCommonPoolParallelism() + 1) / 2));
	private Raster[] raster;
	private BufferedImage back;
	/** While a window is dragged to another shape, the picture is stretched for a moment rather than set up anew every frame. */
	private static final long RESIZE_NANOS = 200_000_000L;
	private Dimension size;
	private long resized;

	FramePainter(Client client, FloatingOverlay overlay, Executor worker)
	{
		this.scene = new FloatingScene(client);
		this.overlay = overlay;
		this.worker = worker;
		token = overlay.open();
	}

	/** No frame is being drawn on the worker, so the footage may be changed on this (the client) thread. */
	boolean idle()
	{
		return !busy;
	}

	void grown(boolean scenery, boolean ground)
	{
		scene.grown(scenery, ground);
		nextRefresh = 0;
	}

	void draw(Footage footage, LiveClock clock, Picture picture)
	{
		if (failure != null)
		{
			throw failure;
		}
		// Publish a jump and the new clock together, before any old render can finish.
		synchronized (overlay)
		{
			if (jumps != clock.jumps())
			{
				jumps = clock.jumps();
				lastTime = -1;
			}
			overlay.update(clock.playing());
		}
		if (!overlay.seen())
		{
			return;
		}
		boolean friendView = picture.view == Picture.View.FRIEND;
		Viewpoint camera = overlay.camera(friendView, friendView ? footage.viewAt(clock.time()) : null);
		long now = System.nanoTime();
		Dimension next = picture.size(overlay.shape(), overlay.pixels());
		if (!next.equals(size) && (size == null || now - resized >= RESIZE_NANOS))
		{
			size = next;
			resized = now;
			lastTime = -1;
		}
		// Ticks come every 20 ms: half a tick early is nearer than half a tick late.
		if (!busy && now >= nextFrame - 10_000_000L
			&& (camera != lastCamera || clock.time() != lastTime || now >= nextRefresh))
		{
			long interval = 1_000_000_000L / picture.fps;
			nextFrame = now - nextFrame > interval ? now + interval : nextFrame + interval;
			scene.show(picture);
			submit(footage, clock.time(), camera, now, size);
		}
		// A slow raster need not hold up the next location. Cache access stays on the client thread.
		if (clock.playing() || scene.pending())
		{
			scene.prewarm(footage, clock.time(), now, clock.playing());
		}
	}

	private void submit(Footage footage, double time, Viewpoint camera, long now, Dimension size)
	{
		lastTime = time;
		lastCamera = camera;
		FloatingFrame frame = scene.capture(footage, lastTime, camera);
		// A picture that has stopped only needs updates for camera input, a jump or outstanding cache requests.
		nextRefresh = now + (scene.pending() ? 40_000_000L : 1_000_000_000L);
		if (frame == null)
		{
			back = overlay.display(token, null, "Nobody in view");
			return;
		}
		if (frame.loadingGround)
		{
			// Retry next tick without spending worker time drawing an incomplete floor.
			nextRefresh = now;
			BufferedImage previous = overlay.display(token, null, "Loading scene...");
			if (previous != null)
			{
				back = previous;
			}
			return;
		}
		long version = jumps;
		busy = true;
		worker.execute(() ->
		{
			try
			{
				if (version != jumps)
				{
					return;
				}
				if (raster == null || raster[0].width != size.width || raster[0].height != size.height)
				{
					raster = Raster.bands(size.width, size.height, BANDS);
				}
				if (back == null || back.getWidth() != size.width || back.getHeight() != size.height)
				{
					back = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_RGB);
				}
				frame.render(raster, back);
				// Keep the private back buffer if the clock jumped while this frame was drawing.
				synchronized (overlay)
				{
					if (version == jumps)
					{
						back = overlay.display(token, back,
							frame.actors.isEmpty() ? "Waiting for actor models..." : "");
					}
				}
			}
			catch (RuntimeException e)
			{
				failure = e;
			}
			finally
			{
				busy = false;
			}
		});
	}
}
