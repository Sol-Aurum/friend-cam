package friendcam.viewer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Footage read in pieces must end up the same as one read whole. */
public class LiveReaderTest
{
	private static final String HEADER = "{'type':'friendcam.header','format':'friendcam/4','game':'osrs','osrs':{'cache_revision':1}}";

	private static String pose(double t, int x)
	{
		return "{'type':'osrs.poses','elapsed_s':" + t + ",'payload':{'poses':[['player'," + x
			+ ",210,0,0,-1,-1,0,-1,-1,0,-1]]}}";
	}

	private static String object(double t, String scope, int id, int x)
	{
		return "{'type':'osrs.object','elapsed_s':" + t + ",'payload':{'scope':'" + scope + "','objects':[{'id':" + id
			+ ",'x':" + x + ",'y':210}]}}";
	}

	private static final String[] ROWS = {HEADER, pose(0, 200), object(0, "baseline", 7, 201),
			object(0, "baseline", 8, 202),
			"{'type':'osrs.motion','elapsed_s':0.1,'payload':{'ids':['player'],'samples':[[0,200500,210500,0,-1,0]]}}",
			"{'type':'osrs.graphics','elapsed_s':0.2,'payload':{'spawn':[[1,55,200.5,210.5,0,0,0]],'ran':[0]}}",
			"{'type':'osrs.projectile','elapsed_s':0.3,'payload':{'graphic':9,'from':[200,210,0],'to':[205,210,0],'start_in':0.1,'end_in':1}}",
			pose(.6, 201), object(.6, "despawned", 7, 201), object(.6, "spawned", 9, 201),
			"{'type':'osrs.motion','elapsed_s':0.7,'payload':{'samples':[[0,1000]]}}",
			"{'type':'osrs.graphics','elapsed_s':1.1,'payload':{'end':[1]}}",
			pose(1.2, 202), object(1.2, "spawned", 7, 201), object(1.2, "spawned", 10, 230),
			"{'type':'friendcam.scene','elapsed_s':1.8,'payload':{'dimension':'osrs:instance:1'}}",
			pose(1.8, 300), object(1.8, "baseline", 11, 301), "{'type':'friendcam.end','elapsed_s':2.4}"};

	private static String describe(Footage r, double t)
	{
		Footage.Scene scene = r.sceneAt(t);
		StringBuilder out = new StringBuilder().append(r.duration).append(' ').append(r.scenes.size()).append(' ')
			.append(scene.dimension);
		Footage.Sample at = scene.origin(t);
		out.append(' ').append(at.x).append(',').append(at.y);
		scene.nearby.forEach((block, tracks) ->
		{
			for (List<Footage.Scenery> track : tracks)
			{
				Footage.Scenery o = Footage.at(track, t);
				out.append(" | ").append(block).append(':').append(track.size()).append(':')
					.append(o == null ? "-" : o.id + "" + o.present);
			}
		});
		int showing = 0;
		for (List<WorldEffects.Event> slot : scene.effects.slots)
		{
			WorldEffects.Event e = Footage.at(slot, t);
			if (e != null && t < e.end)
			{
				showing += e.id;
			}
		}
		return out.append(" effects ").append(showing).toString();
	}

	@Test
	public void errorsDoNotQuoteTheData() throws Exception
	{
		FootageReader reader = new FootageReader(new friendcam.capture.MapSquares((square, file) -> null));
		reader.append(List.of(new JsonParser().parse(ROWS[0]).getAsJsonObject()));
		try
		{
			reader.append(List
				.of(new JsonParser().parse("{'type':'friendcam.time','elapsed_s':'<img=1>Mod'}").getAsJsonObject()));
			org.junit.Assert.fail();
		}
		catch (java.io.IOException e)
		{
			assertEquals("Invalid picture data.", e.getMessage());
		}
	}

	@Test
	public void piecesAddUpToTheWhole() throws Exception
	{
		String text = String.join("\n", ROWS).replace('\'', '"');
		Footage whole = Rows.read(text);
		for (int size = 1; size <= ROWS.length; size++)
		{
			FootageReader reader = new FootageReader(new friendcam.capture.MapSquares((square, file) -> null));
			Footage live = null;
			for (int from = 0; from < ROWS.length; from += size)
			{
				List<JsonObject> piece = new ArrayList<>();
				for (int i = from; i < Math.min(ROWS.length, from + size); i++)
				{
					piece.add(new JsonParser().parse(ROWS[i]).getAsJsonObject());
				}
				live = reader.append(piece);
			}
			for (double t = 0; t < 2.4; t += .1)
			{
				assertEquals("pieces of " + size + " at " + t, describe(whole, t), describe(live, t));
			}
		}
	}
}
