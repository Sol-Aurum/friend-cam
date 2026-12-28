package friendcam.viewer;

import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ItemComposition;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.mockito.Mockito.*;
import static org.junit.Assert.*;

public class DropTest
{
	private static final String ORIGIN = "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}";

	private static String row(int t, String scope, String items)
	{
		return "{'type':'osrs.ground_items','elapsed_s':" + t + ",'payload':{'scope':'" + scope
			+ "','base_x':10,'base_y':10,'size':8,'items':[" + items + "]}}";
	}

	private static int count(Footage.Scene scene, double time)
	{
		int count = 0;
		for (List<Footage.Drop> slot : scene.drops)
		{
			Footage.Drop d = Footage.at(slot, time);
			if (d != null && time < d.end)
			{
				count += d.quantity;
			}
		}
		return count;
	}

	@Test
	public void replacementOnlyClearsItsBoxAndJumpsReuseSlots() throws Exception
	{
		Footage.Scene scene = ActorsTest.read(ORIGIN,
			row(1, "scene", "[10,10,0,2,7],[18,10,0,2,1]"),
			row(1, "baseline", "[11,10,1,2,3]"),
			row(2, "despawned", "[10,10,0,2,7]"),
			row(3, "spawned", "[10,10,0,2,1]"),
			row(4, "scene", "[10,10,0,2,12]")).sceneAt(0);
		assertEquals(3, scene.drops.size());
		assertEquals(13, count(scene, 4));
		assertEquals(4, count(scene, 2));
		assertEquals(5, count(scene, 3));
		assertEquals(11, count(scene, 1));
		assertEquals(0, count(scene, .999));
	}

	@Test
	public void malformedAndExcessItemsAreSkipped() throws Exception
	{
		Footage.Scene scene = ActorsTest.read(ORIGIN,
			row(1, "spawned", "[1,1,4,4,4],[1,1,1,2.5,5],[null,0,0,0,1],[1,1,2,1,0]"),
			row(2, "baseline", "[1,1,0,1,1],".repeat(2100) + "[1,1,0,1,1]")).sceneAt(0);
		assertEquals(0, count(scene, 1));
		assertEquals(2048, count(scene, 2));
	}

	@Test
	public void theNearestItemsAndTheBestOfEachPileAreDrawn() throws Exception
	{
		StringBuilder far = new StringBuilder();
		// Listed first, as a scene is: from the south west.
		for (int i = 0; i < 100; i++)
		{
			far.append("[").append(1 + i % 5).append(",").append(1 + i / 5 % 20).append(",0,2,1],");
		}
		Footage r = ActorsTest.read(ORIGIN,
			row(1, "baseline", far + "[10,11,0,1,1],[10,11,0,2,1],[10,11,0,2,1],[10,11,0,3,1],[10,11,0,4,500]"));
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(client.getItemCount()).thenReturn(5);
		Model[] models = new Model[5];
		for (int id = 1; id < 5; id++)
		{
			ItemComposition def = mock(ItemComposition.class);
			ModelData data = mock(ModelData.class);
			models[id] = FloatingSceneTest.triangle();
			when(config.loadData(Definitions.ITEM, id)).thenReturn(new byte[]{0});
			when(client.getItemDefinition(id)).thenReturn(def);
			when(def.getInventoryModel()).thenReturn(70 + id);
			// A stack counts as a whole: 500 of the cheapest are worth the most.
			when(def.getPrice()).thenReturn(id == 4 ? 1 : id * 10);
			when(def.isStackable()).thenReturn(id == 4);
			when(client.loadModelData(70 + id)).thenReturn(data);
			when(client.mergeModels(data)).thenReturn(data);
			when(data.light(64, 768, -50, -10, -50)).thenReturn(models[id]);
		}
		FloatingScene scene = new FloatingScene(client);
		List<FloatingFrame.Instance> drawn = null;
		for (int i = 0; i < 6; i++)
		{
			drawn = scene.capture(r, 1, Viewpoint.HOME).drops;
		}
		assertEquals(48, drawn.size());
		for (int i = 0; i < 3; i++)
		{
			assertEquals("the pile beside the player", 11.5, drawn.get(i).y, 0);
		}
		assertNotEquals(11.5, drawn.get(3).y, 0);
		verify(client, times(1)).loadModelData(74);
		verify(client, never()).loadModelData(71);
	}

	@Test
	public void usesStackThresholdsAndScale()
	{
		Definitions.ItemDef d = Definitions.item(new byte[]{100, 0, 5, 0, 2, 101, 0, 6, 0, 8, 110, 0, 80, 0});
		assertEquals(1, d.variant(1, 1));
		assertEquals(5, d.variant(1, 7));
		assertEquals(6, d.variant(1, 8));
		assertEquals(80, d.sizeX);
	}

	@Test
	public void drawsOnlyActiveNearbyItemsOnThisPlane() throws Exception
	{
		Footage r = ActorsTest.read(ORIGIN, row(1, "spawned", "[11,10,0,2,1],[1,1,2,4,1],[60,60,0,3,1]"),
			row(2, "despawned", "[11,10,0,2,1]"));
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		ItemComposition def = mock(ItemComposition.class);
		ModelData data = mock(ModelData.class);
		Model model = mock(Model.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(client.getItemCount()).thenReturn(5);
		when(config.loadData(Definitions.ITEM, 2)).thenReturn(new byte[]{0});
		when(client.getItemDefinition(2)).thenReturn(def);
		when(def.getInventoryModel()).thenReturn(71);
		when(client.loadModelData(71)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 768, -50, -10, -50)).thenReturn(model);
		when(model.getVerticesCount()).thenReturn(3);
		when(model.getFaceCount()).thenReturn(1);
		when(model.getVerticesX()).thenReturn(new float[3]);
		when(model.getVerticesY()).thenReturn(new float[3]);
		when(model.getVerticesZ()).thenReturn(new float[3]);
		when(model.getFaceIndices1()).thenReturn(new int[]{0});
		when(model.getFaceIndices2()).thenReturn(new int[]{1});
		when(model.getFaceIndices3()).thenReturn(new int[]{2});
		when(model.getFaceColors1()).thenReturn(new int[]{50});
		when(model.getFaceColors2()).thenReturn(new int[]{50});
		when(model.getFaceColors3()).thenReturn(new int[]{50});
		FloatingScene scene = new FloatingScene(client);
		assertEquals(1, scene.capture(r, 1, Viewpoint.HOME).drops.size());
		assertEquals(0, scene.capture(r, 2, Viewpoint.HOME).drops.size());
		assertEquals(11.5, scene.capture(r, 1, Viewpoint.HOME).drops.get(0).x, .001);
		verify(client, times(1)).loadModelData(71);
	}
}
