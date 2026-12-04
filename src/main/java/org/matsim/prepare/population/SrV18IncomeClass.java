package org.matsim.prepare.population;

import java.util.SplittableRandom;

/**
 * Monthly household net income classes of the SrV 2018 survey (variable V_EINK, values 1..10).
 * Bounds are given in EUR per month, lower bound inclusive, upper bound exclusive.
 */
public enum SrV18IncomeClass {

	/** Below 500 EUR. */
	_1(0, 500),
	/** 500 to below 900 EUR. */
	_2(500, 900),
	/** 900 to below 1500 EUR. */
	_3(900, 1500),
	/** 1500 to below 2000 EUR. */
	_4(1500, 2000),
	/** 2000 to below 2600 EUR. */
	_5(2000, 2600),
	/** 2600 to below 3000 EUR. */
	_6(2600, 3000),
	/** 3000 to below 3600 EUR. */
	_7(3000, 3600),
	/** 3600 to below 4600 EUR. */
	_8(3600, 4600),
	/** 4600 to below 5600 EUR. */
	_9(4600, 5600),
	/**
	 * 5600 EUR and more. This class is open in the survey, the upper bound used for sampling is 1.5 times the lower bound.
	 * <p>
	 * Compared to the previously used income column, this upper bound yields a very similar mean income. In contrast to an
	 * upper bound of lower bound + 1000 EUR, it does not create an accumulation of incomes just above 5600 EUR.
	 */
	_10(5600, 8400);

	private final double lowerBound;
	private final double upperBound;

	SrV18IncomeClass(double lowerBound, double upperBound) {
		this.lowerBound = lowerBound;
		this.upperBound = upperBound;
	}

	/**
	 * Returns the income class for the given SrV value (1..10).
	 *
	 * @throws IllegalArgumentException for any other value, e.g. the SrV codes for missing answers (-5, -9, -10)
	 */
	public static SrV18IncomeClass fromValue(int value) {
		if (value < 1 || value > values().length)
			throw new IllegalArgumentException("Invalid SrV income class " + value + ", expected 1.." + values().length);

		return values()[value - 1];
	}

	/**
	 * Value of this class as coded in the SrV (1..10).
	 */
	public int getValue() {
		return ordinal() + 1;
	}

	public double getLowerBound() {
		return lowerBound;
	}

	public double getUpperBound() {
		return upperBound;
	}

	/**
	 * Samples a monthly household net income [EUR] within this class.
	 * Closed classes are sampled uniformly within their bounds. The open class {@link #_10} is sampled from a
	 * half-normal distribution starting at the lower bound with sigma = (upperBound - lowerBound) / 3, truncated at the upper bound.
	 */
	public double sample(SplittableRandom rnd) {
		if (this != _10)
			return lowerBound + rnd.nextDouble() * (upperBound - lowerBound);

		double sigma = (upperBound - lowerBound) / 3;
		double income;
		do {
			income = lowerBound + Math.abs(rnd.nextGaussian()) * sigma;
		} while (income >= upperBound);

		return income;
	}
}
