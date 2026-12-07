package ekuzo.crazyworldprogression.mobforge.script;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.random.RandomGenerator;

/** Random orders for the shuffle and sequence script steps. */
public final class ScriptRandom {
	private ScriptRandom() { }

	/** The numbers 1 to count in random order. */
	public static List<Long> shuffle(int count, RandomGenerator random) {
		List<Long> values = new ArrayList<>();
		for (long value = 1; value <= count; value++) values.add(value);
		for (int i = values.size() - 1; i > 0; i--) Collections.swap(values, i, random.nextInt(i + 1));
		return values;
	}

	/** True when a sequence of this length can make {@code answer} the first value to reach {@code hits}. */
	public static boolean possible(int length, int options, int hits) {
		return options >= 1 && hits >= 1 && length >= hits;
	}

	/**
	 * {@code length} values from 1 to {@code options}: {@code answer} is the first to appear {@code hits} times, every
	 * other value appears fewer than {@code hits} times before that, and the values after it are random.
	 */
	public static List<Long> sequence(int length, int options, long answer, int hits, RandomGenerator random) {
		if (!possible(length, options, hits)) throw new IllegalArgumentException("sequence length must be at least hits");
		if (answer < 1 || answer > options) throw new IllegalArgumentException("sequence answer must be between 1 and " + options);
		// Index of the answer's deciding appearance: the gates before it hold hits - 1 answers and at most
		// hits - 1 of each other value.
		int latest = Math.min(length - 1, (hits - 1) + (options - 1) * (hits - 1));
		int decide = hits - 1 + random.nextInt(latest - (hits - 1) + 1);
		List<Long> before = new ArrayList<>();
		for (int i = 0; i < hits - 1; i++) before.add(answer);
		List<Long> others = new ArrayList<>();
		for (long value = 1; value <= options; value++)
			if (value != answer) for (int i = 0; i < hits - 1; i++) others.add(value);
		for (int i = others.size() - 1; i > 0; i--) Collections.swap(others, i, random.nextInt(i + 1));
		before.addAll(others.subList(0, decide - (hits - 1)));
		for (int i = before.size() - 1; i > 0; i--) Collections.swap(before, i, random.nextInt(i + 1));
		List<Long> values = new ArrayList<>(before);
		values.add(answer);
		while (values.size() < length) values.add(1L + random.nextInt(options));
		return values;
	}
}
