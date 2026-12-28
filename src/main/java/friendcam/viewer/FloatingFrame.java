// From 3D Replay Recorder, Copyright (c) 2026, Zoinkwiz. BSD 2-Clause, see LICENSE-3d-recorder.
package friendcam.viewer;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Private snapshots only. The worker never calls RuneLite or retains a client model. */
final class FloatingFrame
{
	private final float x, y, height;
	private final Viewpoint camera;
	int sky = Raster.BACKGROUND;
	boolean loadingGround;
	/** Blends the light across neighbouring scenery before it is drawn. */
	SceneryLight light;
	/** Drawn over the picture. */
	Hud hud;
	final List<Instance> drops = new ArrayList<>();
	final List<Floor> floor = new ArrayList<>();
	final List<Boat.Placement> decks = new ArrayList<>();
	final List<Instance> underBridge = new ArrayList<>();
	final List<Instance> actors = new ArrayList<>(), effects = new ArrayList<>(), scenery = new ArrayList<>();
	private final Map<Integer, Mesh.Texture> textures;
	private final double brightness;

	FloatingFrame(double x, double y, double height, Viewpoint camera, Map<Integer, Mesh.Texture> textures,
		double brightness)
	{
		this.x = (float) x;
		this.y = (float) y;
		this.height = (float) height;
		this.camera = camera;
		this.textures = textures;
		this.brightness = brightness;
	}

	int objectCount()
	{
		return scenery.size() + underBridge.size();
	}

	/** Paints with several processors at once, each doing its own rows. */
	void render(Raster[] bands, BufferedImage image)
	{
		for (Floor patch : floor)
		{
			patch.prepare();
		}
		if (light != null)
		{
			light.apply(underBridge, scenery);
		}
		Arrays.stream(bands).parallel().forEach(band -> render(band, image));
		if (hud != null)
		{
			hud.draw(image, bands[0]);
		}
	}

	void render(Raster raster, BufferedImage image)
	{
		raster.setBrightness(brightness);
		raster.reset(image, x + camera.x, y + camera.y, height + 90, camera.yaw, camera.pitch, camera.distance, sky);
		// Let the camera see the friend through foreground walls.
		float[][] subject = {raster.project(x * 128, y * 128, height + 45),
				raster.project(x * 128, y * 128, height + 100), raster.project(x * 128, y * 128, height + 155)};
		for (Floor patch : floor)
		{
			raster.ground(patch, textures);
		}
		for (Boat.Placement deck : decks)
		{
			raster.deck(deck, textures);
		}
		do
		{
			// The displaced ground can include the paving beneath the actors' feet.
			for (Instance object : underBridge)
			{
				raster.mesh(object, textures, subject, false);
			}
			for (Instance actor : actors)
			{
				raster.contactShadow(actor.x, actor.y, actor.height);
			}
			for (Instance actor : actors)
			{
				raster.mesh(actor, textures, null, true);
			}
			for (Instance item : drops)
			{
				raster.mesh(item, textures, null, false);
			}
			for (Instance effect : effects)
			{
				raster.mesh(effect, textures, null, false);
			}
			for (Instance object : scenery)
			{
				raster.mesh(object, textures, object.onBoat ? null : subject, false);
			}
		}
		while (raster.repeatForTransparency());
		raster.drawTranslucentFaces();
	}

	static final class Instance
	{
		final Mesh mesh;
		final float x, y, height;
		// Pitch uses the same 2048 units per turn as yaw. Positive points up.
		final int yaw, pitch;
		final boolean decoration, onBoat;
		/** How much higher the ground is under each vertex than under the middle, or null. */
		final float[] lift;
		final float reach;
		/** Set for scenery that shares its light with its neighbours. */
		SceneryLight.Material material;
		/** Three colours a face, -1 first for a face between two pieces. The drawing thread's own. */
		int[] colors;

		Instance(Mesh mesh, double x, double y, double height, int yaw)
		{
			this(mesh, x, y, height, yaw, 0, false, false, null);
		}

		Instance(Mesh mesh, double x, double y, double height, int yaw, boolean decoration, boolean onBoat,
			float[] lift)
		{
			this(mesh, x, y, height, yaw, 0, decoration, onBoat, lift);
		}

		Instance(Mesh mesh, double x, double y, double height, int yaw, int pitch)
		{
			this(mesh, x, y, height, yaw, pitch, false, false, null);
		}

		private Instance(Mesh mesh, double x, double y, double height, int yaw, int pitch,
			boolean decoration, boolean onBoat, float[] lift)
		{
			this.lift = lift;
			float most = 0;
			if (lift != null)
			{
				for (float by : lift)
				{
					most = Math.max(most, Math.abs(by));
				}
			}
			reach = most;
			this.decoration = decoration;
			this.onBoat = onBoat;
			this.mesh = mesh;
			this.x = (float) x;
			this.y = (float) y;
			this.height = (float) height;
			this.yaw = yaw;
			this.pitch = pitch;
		}

		float ground(int vertex)
		{
			return lift == null ? height : height + lift[vertex];
		}
	}
}
