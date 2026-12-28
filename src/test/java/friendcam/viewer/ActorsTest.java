package friendcam.viewer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ActorsTest
{
	private final Client client = mock(Client.class);
	private final CacheModels models = new CacheModels(client);

	static Footage read(String... rows) throws Exception
	{
		String header = "{'type':'friendcam.header','format':'friendcam/2','game':'osrs'}\n";
		String data = (header + String.join("\n", rows)).replace('\'', '"');
		return Rows.read(differences(data));
	}

	/** Fixtures give motion in tiles; the footage gives thousandths, as the change since the figure's last. */
	private static String differences(String data)
	{
		Map<String, long[]> last = new HashMap<>();
		StringBuilder out = new StringBuilder();
		for (String line : data.split("\n"))
		{
			if (line.contains("\"samples\""))
			{
				JsonObject row = new JsonParser().parse(line).getAsJsonObject();
				for (JsonElement e : row.getAsJsonObject("payload").getAsJsonArray("samples"))
				{
					JsonArray sample = e.getAsJsonArray();
					long[] at = last.computeIfAbsent(sample.get(0).getAsString(), id -> new long[2]);
					for (int i = 0; i < 2; i++)
					{
						long now = Math.round(sample.get(i + 1).getAsDouble() * 1000);
						sample.set(i + 1, new JsonPrimitive(now - at[i]));
						at[i] = now;
					}
				}
				line = row.toString();
			}
			out.append(line).append('\n');
		}
		return out.toString();
	}

	private static String poses(double t, String... entries)
	{
		return "{'type':'osrs.poses','elapsed_s':" + t + ",'payload':{'poses':[" + String.join(",", entries) + "]}}";
	}

	private static String pose(String id, int x, int slot)
	{
		int npc = id.startsWith("npc") ? 7 : -1;
		return "['" + id + "'," + x + ",10,0,0,-1,-1,0,-1," + npc + ",0," + slot + "]";
	}

	private List<String> visible(Footage footage, double t, Viewpoint camera)
	{
		Footage.Scene scene = footage.sceneAt(t);
		return Actors.visible(footage, scene, scene.origin(t), t, camera, models).stream()
			.map(f -> f.actor.id).collect(Collectors.toList());
	}

	@Test
	public void lowestClientSlotWinsAcrossPlayersAndNpcsEvenWithFineMotion() throws Exception
	{
		Footage r = read(poses(0, pose("npc:a", 10, 32), pose("player:a", 10, 17), pose("npc:b", 10, 4)),
			"{'type':'osrs.motion','payload':{'samples':[['npc:b',10.5,10.5,0,0,-1,0,-1]]}}",
			poses(.6, pose("npc:a", 10, 32), pose("player:a", 10, 17), pose("npc:b", 10, 4)),
			poses(1.2, pose("npc:a", 10, 32), pose("player:a", 10, 17)));
		assertEquals(List.of("npc:b"), visible(r, 0, Viewpoint.HOME));
		assertEquals(List.of("player:a"), visible(r, 1.2, Viewpoint.HOME));
		assertEquals(List.of("npc:b"), visible(r, .6, Viewpoint.HOME));
	}

	@Test
	public void walkersAndTheFriendStayWhileOtherSettledFiguresAreCovered() throws Exception
	{
		Footage r = read(
			poses(0, pose("player", 10, 9), pose("npc:a", 10, 2), pose("npc:b", 10, 3), pose("player:b", 10, 4)),
			poses(.6, pose("player", 10, 9), pose("npc:a", 10, 2), pose("npc:b", 10, 3), pose("player:b", 11, 4)));
		assertEquals(List.of("player", "npc:a", "player:b"), visible(r, 0, Viewpoint.HOME));
	}

	@Test
	public void aMissingSlotUsesTheCameraAndAHiddenVariantCannotCoverTheTile() throws Exception
	{
		Footage r = read(poses(0, pose("npc:a", 10, -1), pose("npc:b", 10, 2)),
			"{'type':'osrs.motion','payload':{'samples':[['npc:a',10.5,10.2,0,0,-1,0,-1],['npc:b',10.5,10.8,0,0,-1,0,-1]]}}",
			"{'type':'osrs.npc_variant','elapsed_s':0.7,'user_id':'npc:a','payload':{'shown_npc_id':-1}}",
			"{'type':'osrs.npc_variant','elapsed_s':1.4,'user_id':'npc:a','payload':{'shown_npc_id':21}}");
		assertEquals(List.of("npc:a"), visible(r, 0, Viewpoint.HOME));
		assertEquals(List.of("npc:b"), visible(r, 0, Viewpoint.HOME.drag(1024 / 3f, 0, false)));
		assertEquals(List.of("npc:b"), visible(r, .8, Viewpoint.HOME));
		assertEquals(21, r.sceneAt(1.4).actors.get("npc:a").sample(1.4).npcId);
		assertEquals(7, r.sceneAt(0).actors.get("npc:a").sample(0).npcId);
	}

	@Test
	public void largeNpcOriginIsCentredOnceForTickAndMotionRows() throws Exception
	{
		IndexDataBase config = mock(IndexDataBase.class);
		when(client.getIndexConfig()).thenReturn(config);
		when(config.loadData(Definitions.NPC, 7)).thenReturn(new byte[]{12, 3, 0});
		Footage r = read(poses(0, pose("npc:a", 10, 3), pose("npc:b", 10, 2)),
			"{'type':'osrs.motion','payload':{'samples':[['npc:b',11.5,11.5,0,0,-1,0,-1]]}}");
		assertEquals(List.of("npc:b"), visible(r, 0, Viewpoint.HOME));
	}
}
