package friendcam.viewer;

import java.util.List;
import java.util.ArrayList;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class VisibleSceneryTest
{
	@Test
	public void displacedFloorExtendsBeyondTheUsualSceneryLimit() throws Exception
	{
		Footage footage = ActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',32,32,0,0,-1,-1,0,-1,-1,0,-1]]}}");
		Footage.Scene scene = footage.sceneAt(0);
		// Fill the central blocks with 800 tiles. The rim crosses into the next
		// block, where ordinary props should remain outside the draw distance.
		for (int i = 0; i <= 800; i++)
		{
			int x = 16 + i % 40, y = i == 800 ? 56 : 16 + i / 40;
			scene.terrain.bridge(x, y);
			for (int dx = 0; dx <= 1; dx++)
			{
				for (int dy = 0; dy <= 1; dy++)
				{
					scene.terrain.corner(0, x + dx, y + dy, -240);
				}
			}
			long key = Footage.Scene.block(x >> 3, y >> 3, 0);
			scene.nearby.computeIfAbsent(key, ignored -> new ArrayList<>())
				.add(List.of(new Footage.Scenery(0, x, y, 3, 8, 10, 0, 0, true)));
			if (i == 800)
			{
				scene.nearby.get(key).add(List.of(new Footage.Scenery(0, x, y, 0, 9, 10, 0, 0, true)));
			}
		}
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		ModelData data = mock(ModelData.class);
		Model paving = FloatingSceneTest.triangle();
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(paving);
		FloatingFrame frame = new FloatingScene(client).capture(footage, 0, Viewpoint.HOME);
		assertEquals(801, frame.underBridge.size());
		assertEquals(56.5, frame.underBridge.get(800).y, 0);
		verify(config, never()).loadData(Definitions.OBJECT, 9);
	}

	@Test
	public void fixedPlacementIsSharedOnlyWhileTheSameObjectIsPresent() throws Exception
	{
		Footage footage = ActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,-1,-1,0,-1,-1,0,-1]]}}",
			"{'type':'osrs.object','payload':{'objects':[{'id':8,'x':12,'y':10}]}}",
			"{'type':'osrs.object','elapsed_s':0.6,'payload':{'scope':'despawned','objects':[{'id':8,'x':12,'y':10}]}}",
			"{'type':'osrs.object','elapsed_s':1.2,'payload':{'scope':'spawned','objects':[{'id':8,'x':12,'y':10}]}}");
		Client client = mock(Client.class);
		IndexDataBase db = mock(IndexDataBase.class);
		ModelData data = mock(ModelData.class);
		Model prop = FloatingSceneTest.triangle();
		when(client.getIndexConfig()).thenReturn(db);
		when(db.loadData(Definitions.OBJECT, 8)).thenReturn(new byte[]{5, 1, 0, 9, 0});
		when(client.loadModelData(9)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(prop);
		FloatingScene scene = new FloatingScene(client);
		FloatingFrame.Instance first = scene.capture(footage, 0, Viewpoint.HOME).scenery.get(0);
		assertSame(first, scene.capture(footage, .1, Viewpoint.HOME).scenery.get(0));
		assertTrue(scene.capture(footage, .8, Viewpoint.HOME).scenery.isEmpty());
		assertNotSame(first, scene.capture(footage, 1.4, Viewpoint.HOME).scenery.get(0));
		assertSame(first, scene.capture(footage, .2, Viewpoint.HOME).scenery.get(0));
	}

	@Test
	public void offscreenCentreKeepsThePartOfTheTriangleInsideTheView()
	{
		Mesh mesh = new Mesh(FloatingSceneTest.triangle(), 128, 128);
		Raster raster = new Raster();
		BufferedImage image = new BufferedImage(704, 396, BufferedImage.TYPE_INT_RGB);
		int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		raster.reset(image, 0, 0, 90, 0, 0, 840);
		assertTrue(raster.project(384, 0, 0)[0] > 704);
		raster.mesh(new FloatingFrame.Instance(mesh, 3, 0, 0, 0), Map.of(), null, false);
		assertTrue(Arrays.stream(pixels).distinct().count() > 1);
		raster.reset(image, 0, 0, 90, 0, 0, 840);
		raster.mesh(new FloatingFrame.Instance(mesh, 0, -12, 0, 0), Map.of(), null, false);
		assertEquals(1, Arrays.stream(pixels).distinct().count());
	}
}
