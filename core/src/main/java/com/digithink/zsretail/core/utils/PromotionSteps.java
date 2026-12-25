package com.digithink.zsretail.core.utils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;

/**
 * 3.12.0, topic 3 (docs/modules/promotion.md, "The progressive promotion"): the steps of a progressive promotion, "piece
 * number: percentage", as one text: "2:10;3:30;4:40". Every piece from the 2nd to the last one has its step, 0 allowed: "buy 2,
 * the 3rd at 20 %" is "2:0;3:20". The first piece has none. After the last step a new cycle starts (the next piece is a first
 * piece again), or the last percentage is kept (PromotionAfterLast).
 * <p>
 * The one place that reads the text: the save's rule, the till's engine and the form's example all ask here, so they cannot
 * count differently.
 */
public final class PromotionSteps {

	/** The last piece number a promotion may name. */
	public static final int LAST_PIECE_MOST = 20;

	/** Why a text is refused ({@link #refusalOf}). */
	public enum Refusal {
		/** No step at all. */
		EMPTY,
		/** Not "piece:percentage" separated by ";". */
		FORMAT,
		/** The first step is not the 2nd piece's, or a piece has no step (piece: the one expected). */
		MISSING_STEP,
		/** A percentage below 0, above 100, or with more than 2 decimals. */
		PERCENTAGE,
		/** Every step is 0: the promotion gives nothing. */
		NO_DISCOUNT,
		/** A piece number above LAST_PIECE_MOST. */
		TOO_MANY
	}

	/** The percentages of the pieces 2, 3, ...: index = piece number - 2. */
	private final double[] percentages;
	private final boolean keepLast;

	private PromotionSteps(double[] percentages, boolean keepLast) {
		this.percentages = percentages;
		this.keepLast = keepLast;
	}

	/** The steps of a progressive promotion; null for any other promotion, and for a text that cannot be read (it then gives nothing). */
	public static PromotionSteps of(Promotion promotion) {
		if (promotion == null || promotion.getBenefitType() != PromotionBenefitType.PROGRESSIVE_DISCOUNT) {
			return null;
		}
		return parse(promotion.getProgressiveSteps(), promotion.getProgressiveAfterLast());
	}

	/** The steps of a text; null when {@link #refusalOf} refuses it. after null: a new cycle. */
	public static PromotionSteps parse(String text, PromotionAfterLast after) {
		Object read = read(text);
		return read instanceof double[] ? new PromotionSteps((double[]) read, after == PromotionAfterLast.KEEP_LAST) : null;
	}

	/** Why the text is not the steps of a promotion; null: it is. */
	public static Refusal refusalOf(String text) {
		Object read = read(text);
		return read instanceof Refusal ? (Refusal) read : null;
	}

	/** The piece number {@link Refusal#MISSING_STEP} expected where the text has another one; 0 when it is not that refusal. */
	public static int missingPieceOf(String text) {
		if (refusalOf(text) != Refusal.MISSING_STEP) {
			return 0;
		}
		int expected = 2;
		for (String part : text.trim().split(";")) {
			String[] step = part.trim().split(":");
			if (Integer.parseInt(step[0].trim()) != expected) {
				return expected;
			}
			expected++;
		}
		return expected;
	}

	/** The percentages of the pieces 2, 3..., or the refusal. */
	private static Object read(String text) {
		if (text == null || text.trim().isEmpty()) {
			return Refusal.EMPTY;
		}
		List<Double> found = new ArrayList<>();
		Refusal later = null; // a refusal that a FORMAT one further on comes before
		for (String part : text.trim().split(";", -1)) {
			String[] step = part.trim().split(":", -1);
			if (step.length != 2 || !step[0].trim().matches("\\d{1,4}") || !step[1].trim().matches("\\d{1,3}([.,]\\d{1,6})?")) {
				return Refusal.FORMAT;
			}
			int piece = Integer.parseInt(step[0].trim());
			BigDecimal percentage = new BigDecimal(step[1].trim().replace(',', '.')).stripTrailingZeros();
			if (later != null) {
				continue;
			}
			if (piece != found.size() + 2) {
				later = Refusal.MISSING_STEP;
			} else if (piece > LAST_PIECE_MOST) {
				later = Refusal.TOO_MANY;
			} else if (percentage.compareTo(BigDecimal.valueOf(100)) > 0 || percentage.scale() > 2) {
				later = Refusal.PERCENTAGE;
			}
			found.add(percentage.doubleValue());
		}
		if (later != null) {
			return later;
		}
		if (found.stream().noneMatch(percentage -> percentage > 0)) {
			return Refusal.NO_DISCOUNT;
		}
		return found.stream().mapToDouble(Double::doubleValue).toArray();
	}

	/** The text as it is stored: "2:10;3:30;4:40", a percentage without useless zeros, a point for its decimals. */
	public String text() {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < percentages.length; i++) {
			text.append(i == 0 ? "" : ";").append(i + 2).append(':').append(BigDecimal.valueOf(percentages[i]).stripTrailingZeros().toPlainString());
		}
		return text.toString();
	}

	/** The last piece number with a step. */
	public int last() {
		return percentages.length + 1;
	}

	/** The first piece number whose percentage is above 0: with fewer pieces the promotion gives nothing, and takes no line. */
	public int first() {
		for (int i = 0; i < percentages.length; i++) {
			if (percentages[i] > 0) {
				return i + 2;
			}
		}
		return Integer.MAX_VALUE; // never: a text read has one
	}

	public boolean keepsLast() {
		return keepLast;
	}

	/** The percentage of the piece of this number (1: the first piece), past the last step by the promotion's choice. */
	public double percentageOf(int piece) {
		if (piece < 1) {
			return 0;
		}
		int at = keepLast ? Math.min(piece, last()) : (piece - 1) % last() + 1;
		return at < 2 ? 0 : percentages[at - 2];
	}

	/**
	 * The percentages of so many pieces counted together, the highest first: the cheapest piece takes the first one, the next
	 * cheapest the second, and so on (the engine and the example give them in that order).
	 */
	public double[] highestFirst(int pieces) {
		double[] given = new double[Math.max(0, pieces)];
		for (int k = 1; k <= given.length; k++) {
			given[k - 1] = percentageOf(k);
		}
		Arrays.sort(given);
		for (int i = 0, j = given.length - 1; i < j; i++, j--) {
			double low = given[i];
			given[i] = given[j];
			given[j] = low;
		}
		return given;
	}

	/**
	 * What these percentages take off pieces at this price, VAT included: each piece's own amount to the millime, then their
	 * sum. Piece by piece, so that two lines of one piece and one line of two give the same amount. The one place that counts
	 * it: the till's engine and the form's example.
	 */
	public static double takesOff(double unitPriceTtc, double[] percentages) {
		double off = 0;
		for (double percentage : percentages) {
			off += Quantities.roundAmount(unitPriceTtc * percentage / 100);
		}
		return Quantities.roundAmount(off);
	}

	/** The percentages of the steps, the 2nd piece's first (the form, the list, the explanation). */
	public double[] percentages() {
		return percentages.clone();
	}
}
