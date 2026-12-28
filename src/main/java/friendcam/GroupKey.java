package friendcam;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Derives a group's relay address and its AES key from the join code, with two separate hashes. Only the address is
 * sent to the relay.
 */
final class GroupKey
{
	private static final String LETTERS = "ABCDEFGHJKMNPQRSTVWXYZ23456789";
	private static final int LENGTH = 20, NONCE = 12;
	private static final SecureRandom RANDOM = new SecureRandom();
	final String address;
	private final SecretKeySpec key;

	GroupKey(String code)
	{
		String clean = clean(code);
		if (clean.length() != LENGTH)
		{
			throw new IllegalArgumentException("That join code is not complete.");
		}
		address = hex(sha256("friendcam address " + clean)).substring(0, 32);
		key = new SecretKeySpec(sha256("friendcam key " + clean), "AES");
	}

	/** About 98 bits, so it can be neither guessed nor worked out from the address. */
	static String create()
	{
		StringBuilder code = new StringBuilder();
		for (int i = 0; i < LENGTH; i++)
		{
			if (i > 0 && i % 5 == 0)
			{
				code.append('-');
			}
			code.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
		}
		return code.toString();
	}

	/** One line to send a friend: where the relay is, and the code. */
	static String invite(String relay, String code)
	{
		return relay.trim() + " " + code.trim();
	}

	/** {relay, code}, or null when it is not an invite. */
	static String[] readInvite(String text)
	{
		String[] parts = text.trim().split("\\s+", 2);
		return parts.length == 2 && parts[0].matches("https?://\\S+") && valid(parts[1]) ? parts : null;
	}

	private static String clean(String code)
	{
		return code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
	}

	static boolean valid(String code)
	{
		return code != null && clean(code).length() == LENGTH;
	}

	/** @param place what the bytes are and where they belong; opening them anywhere else fails */
	byte[] seal(byte[] plain, String place) throws GeneralSecurityException
	{
		byte[] nonce = new byte[NONCE];
		RANDOM.nextBytes(nonce);
		byte[] sealed = cipher(Cipher.ENCRYPT_MODE, nonce, place).doFinal(plain);
		byte[] all = Arrays.copyOf(nonce, NONCE + sealed.length);
		System.arraycopy(sealed, 0, all, NONCE, sealed.length);
		return all;
	}

	byte[] open(byte[] all, String place) throws GeneralSecurityException
	{
		if (all.length < NONCE)
		{
			throw new GeneralSecurityException("Too short.");
		}
		return cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(all, NONCE), place).doFinal(all, NONCE, all.length - NONCE);
	}

	private Cipher cipher(int mode, byte[] nonce, String place) throws GeneralSecurityException
	{
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(mode, key, new GCMParameterSpec(128, nonce));
		cipher.updateAAD(place.getBytes(StandardCharsets.UTF_8));
		return cipher;
	}

	/** A member's address follows from their secret token, so nobody else can post as them. */
	static String member(String token)
	{
		return hex(sha256(token)).substring(0, 32);
	}

	static String token()
	{
		byte[] bytes = new byte[24];
		RANDOM.nextBytes(bytes);
		return hex(bytes);
	}

	private static byte[] sha256(String text)
	{
		try
		{
			return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException e)
		{
			throw new IllegalStateException(e);
		}
	}

	private static String hex(byte[] bytes)
	{
		StringBuilder text = new StringBuilder();
		for (byte b : bytes)
		{
			text.append(String.format("%02x", b));
		}
		return text.toString();
	}
}
