package com.digithink.zsretail.store.cashierchange.service;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.cashierchange.dto.DifferencePartDTO;
import com.digithink.zsretail.store.cashierchange.dto.DifferencePartDTO.Kind;

/**
 * 3.9.0, "passation de caisse" step 6 B5: {@link HolderDifferences} as the screens receive it. The session's differences
 * on the Sessions list and Écarts de caisse are of every payment method: what the cash does not explain is one more part,
 * OTHER_METHODS, so the parts add up to them.
 */
public final class DifferenceParts {

	private DifferenceParts() {
	}

	/** The cash alone (the tickets X / Z, whose CONTRÔLE has a line per method). Null without a count. */
	public static List<DifferencePartDTO> cash(CashierSession session, HolderDifferences.Split split) {
		if (split == null || !split.isCounted()) {
			return null;
		}
		boolean closed = session.getPosUserClosureCash() != null;
		boolean verified = session.getResponsibleClosureCash() != null;
		List<DifferencePartDTO> parts = new ArrayList<>();
		for (HolderDifferences.Part part : split.getParts()) {
			DifferencePartDTO dto = part(part.isAfterClosing() ? Kind.AFTER_CLOSING : Kind.CASHIER, part.names(), part.getLast());
			dto.setDifference(part.getDifference());
			dto.setClosingDifference(!closed ? null : part.isAfterClosing() ? Double.valueOf(0) : dto.getDifference());
			dto.setFinalClosingDifference(verified ? dto.getDifference() : null);
			parts.add(dto);
		}
		return parts;
	}

	/**
	 * Every method: the cash, then the rest of the session's differences when there is one.
	 *
	 * @param closingTotal the session's difference at the closing, as the Sessions list says it; null: none
	 * @param finalTotal the one at the clôture
	 */
	public static List<DifferencePartDTO> all(CashierSession session, HolderDifferences.Split split, Double closingTotal,
			Double finalTotal) {
		List<DifferencePartDTO> parts = cash(session, split);
		if (parts == null) {
			return null;
		}
		List<String> holders = split.getParts().stream().flatMap(p -> p.names().stream()).distinct()
				.collect(Collectors.toList());
		DifferencePartDTO others = part(Kind.OTHER_METHODS, holders, session.getCashier());
		others.setClosingDifference(rest(closingTotal, parts.stream().map(DifferencePartDTO::getClosingDifference)
				.collect(Collectors.toList())));
		others.setFinalClosingDifference(rest(finalTotal, parts.stream().map(DifferencePartDTO::getFinalClosingDifference)
				.collect(Collectors.toList())));
		others.setDifference(others.getFinalClosingDifference() != null ? others.getFinalClosingDifference()
				: others.getClosingDifference());
		if (!others.isNothing()) {
			parts.add(others);
		}
		return parts;
	}

	private static DifferencePartDTO part(Kind kind, List<String> names, UserAccount countsFor) {
		DifferencePartDTO dto = new DifferencePartDTO();
		dto.setKind(kind);
		dto.setCashiers(names);
		dto.setShared(names.size() > 1);
		dto.setCashierId(countsFor == null ? null : countsFor.getId());
		dto.setCashierName(SessionOpeners.name(countsFor));
		return dto;
	}

	private static Double rest(Double total, List<Double> cash) {
		return total == null ? null
				: Quantities.roundAmount(total - cash.stream().mapToDouble(d -> d == null ? 0 : d).sum());
	}
}
