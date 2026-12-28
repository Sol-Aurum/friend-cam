package friendcam;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import friendcam.capture.ChunkWriter;
import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/**
 * Two plugins' network halves talking through the real relay, which has its own repository. Clone it next to this one,
 * or set FRIENDCAM_RELAY to its folder. Without it, the tests that need it are skipped.
 */
public class EndToEndTest
{
	private static final OkHttpClient HTTP = new OkHttpClient();
	private static final Gson GSON = new Gson();
	private static Process server;
	private static String url;

	@BeforeClass
	public static void start() throws Exception
	{
		String set = System.getenv("FRIENDCAM_RELAY");
		File relay = new File(set == null ? "../friend-cam-relay" : set);
		if (!new File(relay, "relay.py").isFile())
		{
			assertNull("no relay.py in FRIENDCAM_RELAY", set);
			return;
		}
		int port;
		try (ServerSocket free = new ServerSocket(0))
		{
			port = free.getLocalPort();
		}
		url = "http://127.0.0.1:" + port;
		ProcessBuilder python = new ProcessBuilder("python3", "relay.py").directory(relay).inheritIO();
		python.environment().put("PORT", "" + port);
		server = python.start();
		for (int i = 0;; i++)
		{
			try (Response r = HTTP.newCall(new Request.Builder().url(url + "/health").build()).execute())
			{
				return;
			}
			catch (IOException e)
			{
				if (i == 50)
				{
					throw e;
				}
				TimeUnit.MILLISECONDS.sleep(100);
			}
		}
	}

	@AfterClass
	public static void stop()
	{
		if (server != null)
		{
			server.destroy();
		}
	}

	private static void needsRelay()
	{
		assumeTrue("relay.py not found, see the class comment", server != null);
	}

	private static JsonObject row(String text)
	{
		return new JsonParser().parse(text.replace('\'', '"')).getAsJsonObject();
	}

	private static Relay.Card card(String name)
	{
		Relay.Card card = new Relay.Card();
		card.name = name;
		card.sharing = true;
		return card;
	}

	private static ChunkWriter writer()
	{
		ChunkWriter writer = new ChunkWriter(GSON);
		writer.open(row(
			"{'type':'friendcam.header','format':'friendcam/4','game':'osrs','osrs':{'cache_revision':1},'spatial':{'dimension':'osrs:surface'}}"));
		return writer;
	}

	private static JsonObject at(double t, int x)
	{
		return row("{'type':'osrs.motion','user_id':'player','elapsed_s':" + t
			+ ",'payload':{'ids':['player'],'samples':[[0," + x + ",10]]}}");
	}

	@Test
	public void aFriendSeesTheTakeInOrderAndTheHostKnowsWhoWatches() throws Exception
	{
		needsRelay();
		GroupKey group = new GroupKey(GroupKey.create());
		Relay host = new Relay(HTTP, GSON, url, group, GroupKey.token()),
			friend = new Relay(HTTP, GSON, url, group, GroupKey.token());
		host.beat(card("Host One"), List.of());
		assertEquals(List.of(friend.me),
			host.me.equals(friend.me) ? null : watchers(friend.beat(card("Friend"), List.of(host.me)), host.me));

		ChunkWriter writer = writer();
		writer.enqueue(at(.5, 100), false);
		writer.enqueue(row("{'type':'osrs.chatbox','elapsed_s':0.6,'payload':{'text':'SECRET'}}"), false);
		writer.enqueue(row("{'type':'presence','user_id':'npc:1','elapsed_s':0.6,'payload':{'npc_id':3}}"), false);
		host.put(1000, 0, writer.pack(writer.cut(1.2)), false);
		writer.enqueue(at(1, 101), false);
		host.put(1000, 1, writer.pack(writer.cut(1.2)), true);
		ChunkWriter second = writer();
		host.put(2000, 0, second.pack(second.cut(1.2)), false);

		// A name with chat markup in it is not a character name.
		new Relay(HTTP, GSON, url, group, GroupKey.token()).beat(card("<img=1>Mod"), List.of());

		List<Relay.Member> members = friend.beat(card("Friend"), List.of(host.me));
		assertEquals(2, members.size());
		Relay.Member seen = members.stream().filter(m -> m.id.equals(host.me)).findFirst()
			.orElseThrow(AssertionError::new);
		assertEquals("Host One", seen.card.name);
		List<String> got = new ArrayList<>();
		List<JsonObject> rows = new ArrayList<>();
		Watcher watcher = new Watcher(host.me, "Host One", friend::get, new Watcher.Screen()
		{
			@Override
			public void chunk(long take, Relay.Chunk chunk)
			{
				got.add(take + (chunk.last ? "!" : ""));
				rows.addAll(chunk.rows);
			}

			@Override
			public void skipTo(long take)
			{
				got.add("skip " + take);
			}

			@Override
			public void trouble(String why)
			{
			}
		}, System::currentTimeMillis);
		Relay.Take first = seen.takes.get(0);
		first.ended = false;
		watcher.known(List.of(first));
		watcher.poll();
		watcher.known(seen.takes);
		watcher.poll();
		assertEquals(List.of("1000", "1000!", "2000"), got);
		assertFalse(rows.toString(), rows.toString().contains("SECRET"));
		assertFalse(rows.toString().contains("world_number"));
	}

	private static List<String> watchers(List<Relay.Member> members, String of)
	{
		return members.stream().filter(m -> m.id.equals(of)).findFirst().orElseThrow(AssertionError::new).watchers;
	}

	@Test
	public void strangersGetNothing() throws Exception
	{
		needsRelay();
		GroupKey group = new GroupKey(GroupKey.create());
		Relay host = new Relay(HTTP, GSON, url, group, GroupKey.token());
		host.beat(card("Host"), List.of());
		host.put(1, 0, writer().pack(List.of(at(0, 1))), false);
		Relay stranger = new Relay(HTTP, GSON, url, new GroupKey(GroupKey.create()), GroupKey.token());
		assertEquals(1, stranger.beat(card("Stranger"), List.of()).size());
		assertNull(stranger.get(host.me, 1, 0));
		// Posting as someone else takes their token.
		try (Response r = HTTP.newCall(new Request.Builder().url(url + "/v1/" + group.address + "/" + host.me)
			.header("Authorization", "Bearer wrong").delete().build()).execute())
		{
			assertEquals(403, r.code());
		}
		assertNotNull(host.get(host.me, 1, 0));
	}

	@Test
	public void aLostTakeIsSkipped() throws Exception
	{
		long[] now = {0};
		List<String> got = new ArrayList<>();
		Watcher watcher = new Watcher("m", "Host", (m, take, n) -> n == 0 ? new Relay.Chunk(List.of(), false) : null,
			new Watcher.Screen()
			{
				@Override
				public void chunk(long take, Relay.Chunk chunk)
				{
					got.add("" + take);
				}

				@Override
				public void skipTo(long take)
				{
					got.add("skip " + take);
				}

				@Override
				public void trouble(String why)
				{
				}
			}, () -> now[0]);
		watcher.known(List.of(take(5)));
		watcher.poll();
		watcher.known(List.of(take(5), take(9)));
		watcher.poll();
		assertEquals(List.of("5"), got);
		now[0] = 13_000;
		watcher.poll();
		assertEquals(List.of("5", "skip 9", "9"), got);
	}

	@Test
	public void anUnreadableTakeIsSkipped() throws Exception
	{
		long[] now = {0};
		List<String> got = new ArrayList<>();
		Watcher watcher = new Watcher("m", "Host", (m, take, n) ->
		{
			if (take == 5)
			{
				throw new IOException("damaged");
			}
			return n == 0 ? new Relay.Chunk(List.of(), false) : null;
		}, new Watcher.Screen()
		{
			@Override
			public void chunk(long take, Relay.Chunk chunk)
			{
				got.add("" + take);
			}

			@Override
			public void skipTo(long take)
			{
				got.add("skip " + take);
			}

			@Override
			public void trouble(String why)
			{
			}
		}, () -> now[0]);
		watcher.known(List.of(take(5)));
		assertThrows(IOException.class, watcher::poll);
		watcher.known(List.of(take(5), take(9)));
		assertThrows(IOException.class, watcher::poll);
		now[0] = 13_000;
		watcher.poll();
		assertEquals(List.of("skip 9", "9"), got);
	}

	private static Relay.Member member(String id, String name, boolean sharing, String note)
	{
		Relay.Member member = new Relay.Member();
		member.id = id;
		member.card = card(name);
		member.card.sharing = sharing;
		member.card.note = note;
		return member;
	}

	@Test
	public void theWindowSaysWhyAFriendStopped()
	{
		assertEquals("", Watcher.trouble("Bob", member("1", "Bob", true, "")));
		assertEquals("Bob stopped sharing", Watcher.trouble("Bob", member("1", "Bob", false, "")));
		assertEquals("Paused: Bob is on a PvP world",
			Watcher.trouble("Bob", member("1", "Bob", true, "on a PvP world")));
		assertEquals("Bob went offline", Watcher.trouble("Bob", member("1", "Bob", true, Relay.Card.LOGGED_OUT)));
		assertEquals("Bob went offline", Watcher.trouble("Bob", null));
	}

	@Test
	public void aFriendIsFoundAgainAfterARestart()
	{
		Relay.Member bob = member("2", "Bob", true, ""), ann = member("3", "Ann", true, "");
		assertSame(bob, Watcher.find(List.of(bob, ann), "1", "Bob"));
		assertSame("the same client under another name", ann, Watcher.find(List.of(bob, ann), "3", "Bob"));
		assertNull(Watcher.find(List.of(ann), "1", "Bob"));
	}

	private static Relay.Take take(long id)
	{
		Relay.Take take = new Relay.Take();
		take.id = id;
		take.chunks = 1;
		return take;
	}
}
