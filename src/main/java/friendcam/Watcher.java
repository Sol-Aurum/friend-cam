package friendcam;

import java.io.IOException;
import java.util.List;
import java.util.function.LongSupplier;

/** Fetches one friend's chunks in order. Runs on one network thread. */
final class Watcher
{
	interface Source
	{
		Relay.Chunk get(String member, long take, int number) throws IOException;
	}

	interface Screen
	{
		void chunk(long take, Relay.Chunk chunk);

		void skipTo(long take);

		/** Why no more is coming, or empty. */
		void trouble(String why);
	}

	/** A chunk missing or unreadable for this long, with a newer take already going, is given up on. */
	private static final long LOST_MS = 12_000, EXPECT_MS = 20_000;
	final String member, name;
	private final Source source;
	final Screen screen;
	private final LongSupplier clock;
	private volatile List<Relay.Take> known = List.of();
	private long take;
	private int number;
	private boolean ended;
	private long lastNews;

	Watcher(String member, String name, Source source, Screen screen, LongSupplier clock)
	{
		this.member = member;
		this.name = name;
		this.source = source;
		this.screen = screen;
		this.clock = clock;
		lastNews = clock.getAsLong();
	}

	/** Between takes, when the relay is asked more often. */
	boolean expecting()
	{
		return (take == 0 || ended) && clock.getAsLong() - lastNews < EXPECT_MS;
	}

	/** The friend among the group's members, or null. Restarting the game gives them a new ID, so the name counts too. */
	static Relay.Member find(List<Relay.Member> members, String id, String name)
	{
		Relay.Member back = null;
		for (Relay.Member member : members)
		{
			if (member.id.equals(id))
			{
				return member;
			}
			if (member.card.name.equals(name))
			{
				back = member;
			}
		}
		return back;
	}

	/** Why the friend is not filming, as far as the group knows, or empty. */
	static String trouble(String name, Relay.Member friend)
	{
		if (friend == null || friend.card.note.equals(Relay.Card.LOGGED_OUT))
		{
			return name + " went offline";
		}
		if (!friend.card.sharing)
		{
			return name + " stopped sharing";
		}
		return friend.card.note.isEmpty() ? "" : "Paused: " + name + " is " + friend.card.note;
	}

	void known(List<Relay.Take> takes)
	{
		known = List.copyOf(takes);
	}

	/** Fetches whatever is waiting. */
	void poll() throws IOException
	{
		while (true)
		{
			if (take == 0 || ended)
			{
				Relay.Take next = next();
				if (next == null)
				{
					return;
				}
				open(next.id);
			}
			Relay.Chunk chunk = null;
			IOException unreadable = null;
			try
			{
				chunk = source.get(member, take, number);
			}
			catch (IOException e)
			{
				unreadable = e;
			}
			if (chunk == null)
			{
				Relay.Take next = next();
				if (next == null || clock.getAsLong() - lastNews < LOST_MS)
				{
					if (unreadable != null)
					{
						throw unreadable;
					}
					return;
				}
				screen.skipTo(next.id);
				open(next.id);
				continue;
			}
			lastNews = clock.getAsLong();
			number++;
			ended = chunk.last;
			screen.chunk(take, chunk);
		}
	}

	private void open(long id)
	{
		take = id;
		number = 0;
		ended = false;
		lastNews = clock.getAsLong();
	}

	/** Tuning in starts at the newest take; after that, each in turn. */
	private Relay.Take next()
	{
		Relay.Take best = null;
		for (Relay.Take t : known)
		{
			if (t.id <= take || t.chunks == 0 || (take == 0 && t.ended))
			{
				continue;
			}
			if (best == null || (take == 0 ? t.id > best.id : t.id < best.id))
			{
				best = t;
			}
		}
		return best;
	}
}
