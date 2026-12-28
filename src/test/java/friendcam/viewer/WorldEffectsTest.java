package friendcam.viewer;

import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class WorldEffectsTest
{
	private static final String ORIGIN = "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}";
	private static final String SHOT = "{'type':'osrs.projectile','payload':{'graphic':199,'from':[10,10,0],"
		+ "'to':[13,10,0],'start_in':0.25,'end_in':1.25,'start_height':80,'end_height':80,'start_pos':128,'slope':32}}";
	private static final String SPARKS = "{'type':'osrs.graphics','payload':{'spawn':[[1,199,10.5,11.5,0,296,3]]}}";

	@Test
	public void projectedArcCoversOnlyTheFlightWithLeadAndPitch() throws Exception
	{
		Footage.Scene scene = ActorsTest.read(ORIGIN, SHOT).sceneAt(0);
		WorldEffects.Event shot = scene.effects.slots.get(0).get(0);
		assertNull(shot.at(scene, null, 0, .249));
		assertNull(shot.at(scene, null, 0, 1.25));
		assertNull(shot.at(scene, null, 1, .75));
		WorldEffects.Place initial = shot.at(scene, null, 0, .25);
		assertEquals(11.5, initial.x, .001);
		assertEquals(80, initial.height, .001);
		assertEquals(1536, initial.yaw);
		assertEquals(256, initial.pitch);
		WorldEffects.Place middle = shot.at(scene, null, 0, .75);
		assertEquals(144, middle.height, .001);
		assertEquals(12.5, middle.x, .001);
		assertEquals(0, middle.pitch);
		assertTrue(shot.at(scene, null, 0, 1.2).pitch < 0);
	}

	@Test
	public void trackedTargetMovesAndMissingTargetUsesTheTileItWasOn() throws Exception
	{
		String tracking = SHOT.replace("'to':", "'target':'player','to':");
		String fallback = SHOT.replace("'to':", "'target':'absent','to':");
		Footage.Scene scene = ActorsTest.read(ORIGIN, tracking, fallback,
			"{'type':'osrs.motion','elapsed_s':0.75,'payload':{'samples':[['player',15.5,10.5,0,0,-1,0,-1]]}}")
			.sceneAt(0);
		assertEquals(2, scene.effects.slots.size());
		assertEquals(13.5, scene.effects.slots.get(0).get(0).at(scene, null, 0, .75).x, .001);
		assertEquals(12.5, scene.effects.slots.get(1).get(0).at(scene, null, 0, .75).x, .001);
	}

	@Test
	public void graphicsRespectKeyLifetimesAndSceneChangesOnAJump() throws Exception
	{
		Footage footage = ActorsTest.read(ORIGIN, SPARKS,
			"{'type':'osrs.graphics','elapsed_s':0.4,'payload':{'end':[1]}}",
			SPARKS.replace("[1,199", "[2,199"), "{'type':'friendcam.scene','elapsed_s':0.5}", ORIGIN);
		assertTrue(footage.sceneAt(.5).effects.slots.isEmpty());
		Footage.Scene scene = footage.sceneAt(.2);
		assertEquals(1, scene.effects.slots.size());
		WorldEffects.Event spark = Footage.at(scene.effects.slots.get(0), .2);
		assertEquals(3, spark.frame);
		assertNull(spark.at(scene, null, 0, .4));
		assertEquals(296, spark.at(scene, null, 0, .2).height, 0);
		assertNotSame(spark, Footage.at(scene.effects.slots.get(0), .4));
	}

	@Test
	public void invalidIntervalsAndInvalidGraphicsAreSkippedAndWorkIsCapped() throws Exception
	{
		Footage.Scene scene = ActorsTest.read(ORIGIN, SHOT.replace("1.25", "0.1"),
			SHOT.replace("1.25", "31.5"), SHOT.replace("1.25", "1e1000"),
			SHOT.replace("[13,10,0]", "[1,2,4]"), SPARKS.replace("296", "1e1000")).sceneAt(0);
		assertTrue(scene.effects.slots.isEmpty());
		String[] many = new String[72];
		java.util.Arrays.fill(many, SHOT);
		many[0] = ORIGIN;
		assertEquals(52, ActorsTest.read(many).sceneAt(0).effects.slots.size());
	}

	private static FloatingScene viewer()
	{
		Client client = mock(Client.class);
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.SPOT, 199)).thenReturn(new byte[]{3, 0, 0, 1, (byte) 155, 0});
		ModelData data = mock(ModelData.class);
		Model model = FloatingSceneTest.triangle();
		when(client.loadModelData(411)).thenReturn(data);
		when(client.mergeModels(data)).thenReturn(data);
		when(data.light(64, 850, -30, -50, -30)).thenReturn(model);
		return new FloatingScene(client);
	}

	@Test
	public void crowdedStationaryEffectsCannotHideAnIncomingShot() throws Exception
	{
		String[] rows = new String[66];
		rows[0] = ORIGIN;
		for (int i = 1; i <= 64; i++)
		{
			rows[i] = SPARKS.replace("[1,199", "[" + i + ",199");
		}
		rows[65] = SHOT;
		Footage footage = ActorsTest.read(rows);
		assertEquals(64, footage.sceneAt(0).effects.slots.size());
		FloatingScene scene = viewer();
		for (double time : new double[]{.3, 1.25, .3})
		{
			FloatingFrame frame = scene.capture(footage, time, Viewpoint.HOME);
			for (int i = 0; i < 12 && frame.effects.size() < 12; i++)
			{
				frame = scene.capture(footage, time, Viewpoint.HOME);
			}
			assertEquals(time < 1.25, frame.effects.stream().anyMatch(effect -> effect.pitch > 0));
			assertTrue(frame.effects.size() <= 12);
		}
	}

	@Test
	public void aShotThatArrivesLaterStillComesFirst() throws Exception
	{
		String[] rows = new String[65];
		rows[0] = ORIGIN;
		for (int i = 1; i <= 64; i++)
		{
			rows[i] = SPARKS.replace("[1,199", "[" + i + ",199");
		}
		WorldEffects effects = ActorsTest.read(rows).sceneAt(0).effects;
		effects.projectile(.2, new com.google.gson.JsonParser().parse(SHOT.replace('\'', '"')).getAsJsonObject()
			.getAsJsonObject("payload"));
		effects.append();
		assertNotNull(effects.slots.get(0).get(0).to);
	}

	@Test
	public void busyFlightPathsLeaveRoomForTheNextStationaryEffect() throws Exception
	{
		String[] rows = new String[66];
		java.util.Arrays.fill(rows, SHOT);
		rows[0] = ORIGIN;
		rows[65] = SPARKS.replace("'payload'", "'elapsed_s':1.5,'payload'");
		Footage footage = ActorsTest.read(rows);
		assertEquals(53, footage.sceneAt(0).effects.slots.size());
		assertEquals(1, viewer().capture(footage, 1.5, Viewpoint.HOME).effects.size());
	}

	@Test
	public void frameSubmitsLocalEffectsAndRemovesExpiredOnes() throws Exception
	{
		Footage footage = ActorsTest.read(ORIGIN, SPARKS, SHOT,
			"{'type':'osrs.graphics','elapsed_s':0.4,'payload':{'end':[1]}}");
		FloatingScene scene = viewer();
		FloatingFrame frame = scene.capture(footage, .3, Viewpoint.HOME);
		for (int i = 0; i < 3 && frame.effects.size() < 2; i++)
		{
			frame = scene.capture(footage, .3, Viewpoint.HOME);
		}
		assertEquals(2, frame.effects.size());
		assertTrue(frame.effects.stream().anyMatch(effect -> effect.height == 296));
		assertTrue(frame.effects.stream().anyMatch(effect -> effect.pitch > 0));
		assertTrue(scene.capture(footage, 1.25, Viewpoint.HOME).effects.isEmpty());
		assertEquals(1, scene.capture(footage, .75, Viewpoint.HOME).effects.size());
	}
}
