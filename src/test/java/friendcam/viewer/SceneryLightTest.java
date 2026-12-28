package friendcam.viewer;

import java.util.List;
import net.runelite.api.Model;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Cave walls and the like are many pieces that have to look like one. */
public class SceneryLightTest
{
	private static final short BROWN = 6 << 10 | 3 << 7 | 60;

	/** A slab a tile wide with its top at 100 and a face on its east side, which only shows when nothing adjoins. */
	private static Mesh slab()
	{
		Model model = mock(Model.class);
		when(model.getVerticesCount()).thenReturn(6);
		when(model.getVerticesX()).thenReturn(new float[]{-64, 64, 64, -64, 64, 64});
		when(model.getVerticesY()).thenReturn(new float[]{-100, -100, -100, -100, 0, 0});
		when(model.getVerticesZ()).thenReturn(new float[]{-64, -64, 64, 64, -64, 64});
		when(model.getFaceCount()).thenReturn(4);
		when(model.getFaceIndices1()).thenReturn(new int[]{0, 0, 1, 1});
		when(model.getFaceIndices2()).thenReturn(new int[]{1, 2, 4, 5});
		when(model.getFaceIndices3()).thenReturn(new int[]{2, 3, 5, 2});
		when(model.getFaceColors1()).thenReturn(new int[4]);
		when(model.getFaceColors2()).thenReturn(new int[4]);
		when(model.getFaceColors3()).thenReturn(new int[4]);
		return new Mesh(model, 128, 128, null, new short[]{BROWN, BROWN, BROWN, BROWN});
	}

	private static FloatingFrame.Instance place(Terrain ground, double x, int layer)
	{
		Mesh mesh = slab();
		double middle = ground.surface(x, 10.5, 0);
		FloatingFrame.Instance piece = new FloatingFrame.Instance(mesh, x, 10.5, middle, 0, false, false,
			ground.lift(mesh, x, 10.5, 0, middle, 0));
		piece.material = new SceneryLight.Material(64, 768, layer);
		return piece;
	}

	private static Terrain hill()
	{
		Terrain ground = new Terrain();
		int[] heights = {0, 0, -80, -240};
		for (int x = 0; x < 4; x++)
		{
			for (int y = 9; y < 13; y++)
			{
				ground.corner(0, 9 + x, y, heights[x]);
			}
		}
		return ground;
	}

	@Test
	public void piecesMeetOnSlopingGround()
	{
		Terrain ground = hill();
		FloatingFrame.Instance west = place(ground, 10.5, 0), east = place(ground, 11.5, 0);
		assertEquals("the edge they share", west.ground(1), east.ground(0), 0);
		assertEquals(80, west.ground(1), 0);
		assertEquals(0, west.ground(0), 0);
		assertEquals(240, east.ground(1), 0);
	}

	@Test
	public void nothingIsBentOnLevelGroundOrPastTheKnownEdge()
	{
		Terrain edge = new Terrain();
		for (int x = 10; x < 12; x++)
		{
			for (int y = 10; y < 12; y++)
			{
				edge.corner(0, x, y, -50);
			}
		}
		assertNull(place(edge, 10.5, 0).lift);
		Terrain level = new Terrain();
		for (int x = 9; x < 13; x++)
		{
			for (int y = 9; y < 13; y++)
			{
				level.corner(0, x, y, -50);
			}
		}
		assertNull(place(level, 10.5, 0).lift);
	}

	@Test
	public void lightRunsOnAcrossTheJoinAndTheFacesInsideItAreGone()
	{
		Terrain ground = hill();
		FloatingFrame.Instance west = place(ground, 10.5, 0), east = place(ground, 11.5, 0);
		SceneryLight light = new SceneryLight();
		light.apply(List.of(), List.of(west));
		int alone = west.colors[1];
		light.apply(List.of(), List.of(west, east));
		assertEquals("west's south-east corner is east's south-west", west.colors[1], east.colors[0]);
		assertNotEquals(alone, west.colors[1]);
		// The side is only between them once something is behind it all the way down.
		assertNotEquals(SceneryLight.HIDDEN, west.colors[2 * 3]);
		FloatingFrame.Instance other = place(ground, 11.5, 2);
		light.apply(List.of(), List.of(west, other));
		assertEquals("another floor's pieces are not neighbours", alone, west.colors[1]);
		FloatingFrame.Instance twin = place(ground, 10.5, 0);
		light.apply(List.of(), List.of(west, twin));
		assertEquals(SceneryLight.HIDDEN, west.colors[2 * 3]);
	}
}
