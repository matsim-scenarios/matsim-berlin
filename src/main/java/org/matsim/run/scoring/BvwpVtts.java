package org.matsim.run.scoring;

/** BVWP 2015, FE 96.996/2011, Tabelle 19, p. 85, Alle Verkehrsmittel / Gesamt. */
final class BvwpVtts {
	private record Point(double km, double eurosPerHour) {}

	// Place each bounded class value at its upper endpoint.
	private static final Point[] POINTS = {
		new Point(10, 4.27),
		new Point(20, 4.77),
		new Point(30, 6.73),
		new Point(40, 7.88),
		new Point(50, 8.89),
		new Point(60, 9.54),
		new Point(70, 10.12),
		new Point(80, 10.59),
		new Point(90, 11.06),
		new Point(100, 11.38),
		new Point(125, 11.94),
		new Point(150, 12.58),
		new Point(175, 13.37),
		new Point(200, 13.87),
		new Point(225, 14.23),
		new Point(250, 14.55),
		new Point(300, 15.02),
		new Point(350, 15.67),
		new Point(400, 16.13),
		new Point(450, 16.55),
		new Point(500, 16.97)
	};

	static double eurosPerHour(double metres) {
		if (!Double.isFinite(metres) || metres < 0) {
			throw new IllegalArgumentException("Invalid beeline distance in metres: " + metres);
		}
		double km = metres / 1000;
		Point left = POINTS[0];
		if (km <= left.km) return left.eurosPerHour;
		for (int i = 1; i < POINTS.length; i++) {
			Point right = POINTS[i];
			if (km <= right.km) {
				double fraction = (km - left.km) / (right.km - left.km);
				return left.eurosPerHour + fraction * (right.eurosPerHour - left.eurosPerHour);
			}
			left = right;
		}
		return 17.92; // The open-ended >500 km class.
	}
}
