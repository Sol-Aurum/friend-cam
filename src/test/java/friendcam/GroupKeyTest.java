package friendcam;

import java.security.GeneralSecurityException;
import org.junit.Test;
import static org.junit.Assert.*;

public class GroupKeyTest
{
	@Test
	public void theSameCodeOpensWhatItSealedHoweverItIsTyped() throws Exception
	{
		String code = GroupKey.create();
		assertTrue(GroupKey.valid(code));
		GroupKey a = new GroupKey(code), b = new GroupKey(" " + code.toLowerCase().replace("-", " "));
		assertEquals(a.address, b.address);
		assertArrayEquals(new byte[]{1, 2}, b.open(a.seal(new byte[]{1, 2}, "x"), "x"));
		assertFalse(code.contains(a.address));
	}

	@Test
	public void anInviteCarriesTheRelayAndTheCode()
	{
		String code = GroupKey.create();
		assertArrayEquals(new String[]{"https://r.example", code},
			GroupKey.readInvite(" " + GroupKey.invite("https://r.example", code) + "\n"));
		assertNull(GroupKey.readInvite(code));
		assertNull(GroupKey.readInvite("https://r.example " + code.substring(3)));
	}

	@Test
	public void otherCodesAndOtherPlacesDoNotOpen() throws Exception
	{
		GroupKey a = new GroupKey(GroupKey.create());
		byte[] sealed = a.seal(new byte[]{1}, "chunk 1");
		assertThrows(GeneralSecurityException.class, () -> a.open(sealed, "chunk 2"));
		assertThrows(GeneralSecurityException.class, () -> new GroupKey(GroupKey.create()).open(sealed, "chunk 1"));
	}
}
