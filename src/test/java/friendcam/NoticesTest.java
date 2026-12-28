package friendcam;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;
import static org.junit.Assert.*;

/** BSD licences must travel with every build, and the Plugin Hub replaces build.gradle, so they are ordinary resources. */
public class NoticesTest
{
	private static String bundled(String name) throws IOException
	{
		try (InputStream in = FriendCamPlugin.class.getResourceAsStream(name))
		{
			assertNotNull(name, in);
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@Test
	public void everyLicenceIsInTheJar() throws IOException
	{
		assertEquals(Files.readString(Path.of("LICENSE")), bundled("LICENSE"));
		assertTrue(bundled("LICENSE").contains("Zoinkwiz"));
		assertTrue(bundled("LICENSE-3d-recorder").contains("Zoinkwiz"));
		String others = bundled("THIRD-PARTY-NOTICES.md");
		for (String holder : new String[]{"Adam", "ScreteMonge", "SANDR"})
		{
			assertTrue(holder, others.contains("Copyright (c)") && others.contains(holder));
		}
	}
}
