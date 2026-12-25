package com.digithink.zsretail.core.seller;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.SellerRow;
import com.digithink.zsretail.core.link.dto.SellerListDTO;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 3.12.0 (ZEN): what a list of the head office does to the sellers of a store (docs/modules/sellers.md, "Sellers from the
 * headoffice"). The store applies it; the head office runs the same rules on the sellers a store told, to show the result before
 * the list is validated. Nothing is written here.
 */
@Getter
public final class SellerListPlan {

	/** The list would leave no active seller at a store where a seller is mandatory: refused whole. */
	public static final String NO_ACTIVE_SELLER = "NO_ACTIVE_SELLER";

	public enum Kind {
		/** Nobody has this code at the store: a new seller. */
		CREATED,
		/** The store's own seller with the same code and the same name: the head office's from now on, his history kept. */
		TAKEN_OVER,
		/** Already the head office's: his name, his card, active again. */
		KEPT,
		/** The store has this code for another name: not applied, its seller stays as he is. */
		OTHER_NAME
	}

	/** One seller of the list; {@code row}: the store's seller concerned, null for a new one. */
	@Getter
	@AllArgsConstructor
	public static final class Line {
		private final Kind kind;
		private final SellerListDTO.Seller seller;
		private final SellerRow row;
	}

	private final List<Line> lines = new ArrayList<>();
	/** The active sellers of the store the list does not have: inactive once applied, never deleted. */
	private final List<SellerRow> switchedOff = new ArrayList<>();
	/** {@link #NO_ACTIVE_SELLER}, or null: the list can be applied. */
	private String refusal;

	private SellerListPlan() {
	}

	public static SellerListPlan of(List<SellerListDTO.Seller> list, Collection<SellerRow> store, boolean mandatory) {
		Map<String, SellerRow> byKey = new HashMap<>();
		Map<String, SellerRow> byCode = new HashMap<>();
		for (SellerRow row : store) {
			if (row.getKey() != null) {
				byKey.put(row.getKey(), row);
			}
			byCode.put(upper(row.getCode()), row);
		}
		SellerListPlan plan = new SellerListPlan();
		Set<SellerRow> concerned = new LinkedHashSet<>();
		boolean active = false;
		for (SellerListDTO.Seller seller : list) {
			SellerRow holder = byCode.get(upper(seller.getCode()));
			SellerRow known = byKey.get(seller.getKey());
			Line line;
			if (known != null && (holder == null || holder == known)) {
				line = new Line(Kind.KEPT, seller, known);
			} else if (holder == null) {
				line = new Line(Kind.CREATED, seller, null);
			} else {
				line = new Line(sameName(holder.getName(), seller.getName()) ? Kind.TAKEN_OVER : Kind.OTHER_NAME, seller, holder);
			}
			plan.lines.add(line);
			if (line.row != null) {
				concerned.add(line.row);
			}
			active |= line.kind != Kind.OTHER_NAME || line.row.isActive();
		}
		for (SellerRow row : store) {
			if (row.isActive() && !concerned.contains(row)) {
				plan.switchedOff.add(row);
			}
		}
		plan.refusal = mandatory && !active ? NO_ACTIVE_SELLER : null;
		return plan;
	}

	public List<Line> lines(Kind kind) {
		List<Line> found = new ArrayList<>();
		for (Line line : lines) {
			if (line.kind == kind) {
				found.add(line);
			}
		}
		return found;
	}

	/** The capitals, the accents and the spaces too many apart. */
	public static boolean sameName(String one, String two) {
		return words(one).equals(words(two));
	}

	private static String words(String name) {
		return name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
				.replaceAll("[\\s\\u00A0]+", " ").trim().toUpperCase(Locale.ROOT);
	}

	private static String upper(String code) {
		return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
	}
}
