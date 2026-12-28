package friendcam.viewer;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ObjectTest
{
	@Test
	public void objectTransformsUseThreeByteIdsAndAnOptionalFallback()
	{
		Definitions.ObjectDef normal = Definitions.object(new byte[]{
				97, 0, 1, -1, -1, 1, -1, -1, -1, 1, 2, 3, 5, 1, 0, 42, 0});
		assertTrue(normal.impostors);
		assertArrayEquals(new int[]{42}, normal.models);
		Definitions.ObjectDef fallback = Definitions.object(new byte[]{
				98, 0, 1, -1, -1, 1, 2, 3, 0, 4, 5, 6, 7, 1, 0, 1, 0, 2, 0});
		assertTrue(fallback.impostors);
		assertArrayEquals(new int[]{65538}, fallback.models);
		assertThrows(IllegalArgumentException.class, () -> Definitions.object(new byte[]{97, 0, 1, -1, -1, 0, 1, 2}));
		assertThrows(IllegalArgumentException.class, () -> Definitions.object(new byte[]{98, 0, 1, -1, -1, 0, 0}));
	}

	private static String object(double time, String scope, int variant)
	{
		return "{'type':'osrs.object','elapsed_s':" + time + ",'payload':{'scope':'" + scope
			+ "','objects':[{'id':57028,'x':10,'y':10" + (variant < 0 ? "" : ",'impostor_id':" + variant) + "}]}}";
	}

	@Test
	public void replacementsShareOneTrackAndNeverBackdateLaterLooks() throws Exception
	{
		Footage footage = ActorsTest.read(
			"{'type':'osrs.poses','payload':{'poses':[['player',10,10,0,0,-1,-1,0,-1,-1,0,-1]]}}",
			object(.2, "baseline", 57064), object(.6, "despawned", -1), object(.6, "spawned", 57065),
			object(1.2, "despawned", -1), object(1.2, "baseline", 57066), object(1.8, "despawned", -1));
		Footage.Scene scene = footage.sceneAt(0);
		assertEquals(1, scene.objects.size());
		List<Footage.Scenery> track = scene.objects.values().iterator().next();
		assertFalse(Footage.at(track, 1.8).present);
		assertEquals(57066, Footage.at(track, 1.2).id);
		assertEquals(57065, Footage.at(track, .6).id);
		assertEquals(57064, Footage.at(track, 0).id);
	}
}
