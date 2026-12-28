package friendcam.viewer;

/** How far things that hang on a wall stand out from it, as when the game loads a scene. In 1/128 tiles, y to the north. */
final class WallOffset
{
	static final int[] DIAGONAL_X = {1, -1, -1, 1}, DIAGONAL_Y = {-1, -1, 1, 1};
	private static final int[] X = {1, 0, -1, 0}, Y = {0, -1, 0, 1};

	private WallOffset()
	{
	}

	static boolean applies(Footage.Scenery object)
	{
		return object.kind == 3 && (object.type == 5 || object.type == 6 || object.type == 8);
	}

	static int x(Footage.Scenery object, int thickness)
	{
		return object.type == 5 ? thickness * X[object.orientation & 3]
			: thickness / 2 * DIAGONAL_X[object.orientation & 3];
	}

	static int y(Footage.Scenery object, int thickness)
	{
		return object.type == 5 ? thickness * Y[object.orientation & 3]
			: thickness / 2 * DIAGONAL_Y[object.orientation & 3];
	}
}
