package org.matsim.prepare.population;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SrVIncomeClassTest {

	private static final int N = 100_000;

	@Test
	void fromValue() {
		for (int v = 1; v <= 10; v++) {
			assertThat(SrVIncomeClass.fromValue(v).getValue()).isEqualTo(v);
		}

		assertThat(SrVIncomeClass.fromValue(1)).isEqualTo(SrVIncomeClass._1);
		assertThat(SrVIncomeClass.fromValue(10)).isEqualTo(SrVIncomeClass._10);
	}

	@Test
	void invalidValues() {
		for (int v : new int[]{0, 11, -5, -9, -10}) {
			assertThatThrownBy(() -> SrVIncomeClass.fromValue(v))
				.isInstanceOf(IllegalArgumentException.class);
		}
	}

	@Test
	void boundsAreContiguous() {
		SrVIncomeClass[] classes = SrVIncomeClass.values();
		assertThat(classes[0].getLowerBound()).isEqualTo(0);

		for (int i = 1; i < classes.length; i++) {
			assertThat(classes[i].getLowerBound()).isEqualTo(classes[i - 1].getUpperBound());
		}
	}

	@Test
	void uniformIncomeWithinClassBounds() {
		SplittableRandom rnd = new SplittableRandom(0);

		for (SrVIncomeClass c : SrVIncomeClass.values()) {
			if (c == SrVIncomeClass._10)
				continue;

			double sum = 0;
			for (int i = 0; i < N; i++) {
				double income = c.sample(rnd);
				assertThat(income).isGreaterThanOrEqualTo(c.getLowerBound()).isLessThan(c.getUpperBound());
				sum += income;
			}

			assertThat(sum / N)
				.as("Mean of class %s", c)
				.isCloseTo((c.getLowerBound() + c.getUpperBound()) / 2, Offset.offset((c.getUpperBound() - c.getLowerBound()) * 0.01));
		}
	}

	@Test
	void halfNormalIncomeForOpenUpperClass() {
		SplittableRandom rnd = new SplittableRandom(0);
		double lower = 5600;
		double upper = 8400;

		assertThat(SrVIncomeClass._10.getUpperBound()).isEqualTo(upper);

		double sum = 0;
		for (int i = 0; i < N; i++) {
			double income = SrVIncomeClass._10.sample(rnd);
			assertThat(income).isGreaterThanOrEqualTo(lower).isLessThan(upper);
			sum += income;
		}

		// Mean of a half-normal distribution: sigma * sqrt(2 / pi), truncation at 3 sigma has only a minor effect
		double sigma = (upper - lower) / 3;
		assertThat(sum / N).isCloseTo(lower + sigma * Math.sqrt(2 / Math.PI), Offset.offset(20.0));
	}
}
