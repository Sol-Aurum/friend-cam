package friendcam.capture;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class TakeTest
{
	/** The window works out "5 s behind" from this. */
	@Test
	public void aTakeIsNamedAfterTheMomentFilmingBegan()
	{
		long[] now = {1_000_000};
		Client client = mock(Client.class);
		Player me = mock(Player.class);
		when(me.getWorldLocation()).thenReturn(new WorldPoint(3200, 3200, 0));
		WorldView view = mock(WorldView.class);
		IndexedObjectSet<?> empty = mock(IndexedObjectSet.class);
		when(empty.iterator()).thenAnswer(call -> Collections.emptyIterator());
		doReturn(empty).when(view).npcs();
		doReturn(empty).when(view).players();
		when(client.getTopLevelWorldView()).thenReturn(view);
		when(client.getLocalPlayer()).thenReturn(me);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		Widget welcome = mock(Widget.class);
		when(client.getWidget(InterfaceID.WelcomeScreen.UNIVERSE)).thenReturn(welcome);
		List<Long> takes = new ArrayList<>();
		Camera camera = new Camera(client, new Gson(), (writer, take, number, rows, last) -> takes.add(take),
			() -> now[0] * 1_000_000, () -> now[0]);
		camera.every(2);
		for (int i = 0; i < 20; i++, now[0] += 600)
		{
			camera.gameTick(true);
		}
		when(welcome.isHidden()).thenReturn(true);
		long began = now[0];
		for (int i = 0; i < 6; i++, now[0] += 600)
		{
			camera.gameTick(true);
		}
		camera.stop("done");
		assertTrue(takes.size() > 1);
		for (long take : takes)
		{
			assertEquals(began, take);
		}
	}
}
