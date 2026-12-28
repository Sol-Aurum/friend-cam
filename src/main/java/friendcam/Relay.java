package friendcam;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** One group on the relay. Blocking calls, never on the client or Swing thread. */
final class Relay
{
	private static final Pattern NAME = Pattern.compile("[\\p{Alnum} _\u00a0-]{1,12}");
	private static final int MAX_CHUNK = 8 * 1024 * 1024, MAX_PLAIN = 16 * 1024 * 1024;
	private static final MediaType BINARY = MediaType.get("application/octet-stream"),
		JSON = MediaType.get("application/json");

	static final class Take
	{
		long id;
		int chunks;
		boolean ended;
	}

	static final class Member
	{
		String id, blob;
		List<Take> takes = new ArrayList<>();
		List<String> watchers = new ArrayList<>();
		/** From the blob, once opened. */
		transient Card card;
	}

	/** What members tell each other about themselves. The relay cannot read it. */
	static final class Card
	{
		String name;
		boolean sharing;
		static final String LOGGED_OUT = "logged out";
		/** Why nothing is being filmed, or empty. */
		String note = "";

		/** Its game files lack some scenery it is watching, so whoever films it sends everything. */
		boolean whole;

		/** Checks what another client sent before it reaches the chat box and side panel. */
		boolean sane()
		{
			return name != null && NAME.matcher(name).matches() && note != null && note.length() <= 40;
		}
	}

	static final class Chunk
	{
		final List<JsonObject> rows;
		final boolean last;

		Chunk(List<JsonObject> rows, boolean last)
		{
			this.rows = rows;
			this.last = last;
		}
	}

	private static final class Reply
	{
		List<Member> members;
	}

	private final OkHttpClient http;
	private final Gson gson;
	private final HttpUrl base;
	private final GroupKey group;
	private final String token;
	final String me;

	Relay(OkHttpClient http, Gson gson, String url, GroupKey group, String token)
	{
		this.http = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).followRedirects(false).cache(null).build();
		this.gson = gson;
		this.group = group;
		this.token = token;
		me = GroupKey.member(token);
		HttpUrl parsed = HttpUrl.parse(url.trim());
		if (parsed == null)
		{
			throw new IllegalArgumentException("The relay address is not a web address.");
		}
		base = parsed;
	}

	private HttpUrl.Builder at(String member)
	{
		return base.newBuilder().addPathSegments("v1/" + group.address + "/" + member);
	}

	/** Reports this member's card and who it watches. Returns everyone in the group. */
	List<Member> beat(Card card, Collection<String> watching) throws IOException
	{
		String body;
		try
		{
			byte[] blob = group.seal(gson.toJson(card).getBytes(StandardCharsets.UTF_8), "card " + me);
			body = gson.toJson(Map.of("blob", Base64.getEncoder().encodeToString(blob), "watch", watching));
		}
		catch (GeneralSecurityException e)
		{
			throw new IOException(e);
		}
		Request request = new Request.Builder().url(at(me).addPathSegment("beat").build())
			.header("Authorization", "Bearer " + token)
			.post(RequestBody.create(JSON, body)).build();
		Reply reply;
		try (Response response = http.newCall(request).execute())
		{
			if (response.code() == 403)
			{
				throw new IOException("it doesn't serve this group. Send the group ID to whoever runs it.");
			}
			if (response.code() != 200)
			{
				throw new IOException("it answered " + response.code() + ".");
			}
			reply = gson.fromJson(new String(limited(response, 1 << 20), StandardCharsets.UTF_8), Reply.class);
		}
		catch (com.google.gson.JsonParseException e)
		{
			throw new IOException("That address is not a Friend Cam relay.");
		}
		if (reply == null || reply.members == null)
		{
			throw new IOException("That address is not a Friend Cam relay.");
		}
		for (Member member : reply.members)
		{
			try
			{
				byte[] plain = group.open(Base64.getDecoder().decode(member.blob), "card " + member.id);
				member.card = gson.fromJson(new String(plain, StandardCharsets.UTF_8), Card.class);
			}
			catch (GeneralSecurityException | RuntimeException e)
			{
				member.card = null;
			}
		}
		reply.members.removeIf(member -> member.card == null || !member.card.sane());
		return reply.members;
	}

	void leave() throws IOException
	{
		http.newCall(
			new Request.Builder().url(at(me).build()).header("Authorization", "Bearer " + token).delete().build())
			.execute().close();
	}

	void put(long take, int number, byte[] packed, boolean last) throws IOException
	{
		byte[] sealed;
		try
		{
			sealed = group.seal(packed, place(me, take, number));
		}
		catch (GeneralSecurityException e)
		{
			throw new IOException(e);
		}
		HttpUrl url = at(me).addPathSegment(Long.toString(take)).addPathSegment(Integer.toString(number))
			.addQueryParameter("last", last ? "1" : "0").build();
		try (Response response = http.newCall(new Request.Builder().url(url).header("Authorization", "Bearer " + token)
			.put(RequestBody.create(BINARY, sealed)).build()).execute())
		{
			if (response.code() != 204)
			{
				throw new IOException("The relay refused the picture (" + response.code() + ").");
			}
		}
	}

	/** Null when it has not been uploaded, or is gone. */
	Chunk get(String member, long take, int number) throws IOException
	{
		HttpUrl url = at(member).addPathSegment(Long.toString(take)).addPathSegment(Integer.toString(number)).build();
		try (Response response = http
			.newCall(new Request.Builder().url(url).header("Authorization", "Bearer " + token).build()).execute())
		{
			if (response.code() == 404)
			{
				return null;
			}
			if (response.code() != 200)
			{
				throw new IOException("The relay answered " + response.code() + ".");
			}
			byte[] packed = group.open(limited(response, MAX_CHUNK), place(member, take, number));
			return new Chunk(unpack(packed), "1".equals(response.header("X-Last")));
		}
		catch (GeneralSecurityException e)
		{
			throw new IOException("A piece of the picture could not be decrypted.");
		}
	}

	private static String place(String member, long take, int number)
	{
		return "chunk " + member + " " + take + " " + number;
	}

	private static byte[] limited(Response response, int max) throws IOException
	{
		byte[] bytes = response.body().byteStream().readNBytes(max + 1);
		if (bytes.length > max)
		{
			throw new IOException("The relay sent too much.");
		}
		return bytes;
	}

	static List<JsonObject> unpack(byte[] packed) throws IOException
	{
		List<JsonObject> rows = new ArrayList<>();
		try (BufferedReader in = new BufferedReader(new InputStreamReader(
			new Capped(new GZIPInputStream(new ByteArrayInputStream(packed))), StandardCharsets.UTF_8)))
		{
			for (String line; (line = in.readLine()) != null;)
			{
				rows.add(new JsonParser().parse(line).getAsJsonObject());
			}
		}
		catch (RuntimeException e)
		{
			throw new IOException("A piece of the picture could not be read.", e);
		}
		return rows;
	}

	/** A small file can unpack into a huge one. */
	private static final class Capped extends java.io.FilterInputStream
	{
		private long left = MAX_PLAIN;

		Capped(java.io.InputStream in)
		{
			super(in);
		}

		@Override
		public int read() throws IOException
		{
			int b = super.read();
			if (b >= 0)
			{
				spend(1);
			}
			return b;
		}

		@Override
		public int read(byte[] to, int at, int length) throws IOException
		{
			int n = super.read(to, at, length);
			if (n > 0)
			{
				spend(n);
			}
			return n;
		}

		private void spend(int n) throws IOException
		{
			if ((left -= n) < 0)
			{
				throw new IOException("Too large.");
			}
		}
	}
}
