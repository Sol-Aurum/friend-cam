package friendcam.viewer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Reads footage written out as lines of JSON. */
final class Rows
{
	static Footage read(String text) throws IOException
	{
		List<JsonObject> rows = new ArrayList<>();
		for (String line : text.split("\n"))
		{
			if (!line.isBlank())
			{
				rows.add(new JsonParser().parse(line).getAsJsonObject());
			}
		}
		return new FootageReader(new friendcam.capture.MapSquares((square, file) -> null)).append(rows);
	}
}
