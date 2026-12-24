package com.digithink.zsretail.headoffice.paymentmethod;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.headoffice.service.HoConventionPaymentMethodSource;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 3.12.0 (ZEN): the payment method codes the stores really use (the tickets received) that a list does not have: a store that
 * receives the list switches such a method off. No scan of the payments (3.4 million at ZEN): the codes are walked by seeks of
 * ix_ho_ticket_payment_method, the payments counted on that index for the missing codes only, their last date read on the 100
 * last rows received of the code.
 */
@Component
public class HoReceivedPaymentCodes {

	static final String COUNT = "select count(*) from ho_ticket_payment where payment_method_code = cast(? as varchar(255))";
	static final String LAST_DATE = "select max(latest.payment_date) from (select top 100 payment_date from ho_ticket_payment"
			+ " where payment_method_code = cast(? as varchar(255)) order by id desc) latest";

	private final JdbcTemplate jdbc;

	public HoReceivedPaymentCodes(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** One code found in the tickets received and not in the list. */
	@Data
	@AllArgsConstructor
	public static class Missing {
		private final String code;
		/** Its last name. */
		private final String name;
		private final long payments;
		private final LocalDateTime lastDate;
	}

	public List<Missing> missingFrom(Collection<String> codesOfTheList) {
		Set<String> known = codesOfTheList.stream().map(ConventionPaymentMethods::key).collect(Collectors.toSet());
		List<Missing> missing = new ArrayList<>();
		for (Map.Entry<String, String> used : HoConventionPaymentMethodSource.codesUsed(jdbc).entrySet()) {
			if (!known.contains(ConventionPaymentMethods.key(used.getKey()))) {
				missing.add(new Missing(used.getKey(), used.getValue(), jdbc.queryForObject(COUNT, Long.class, used.getKey()),
						jdbc.queryForObject(LAST_DATE, LocalDateTime.class, used.getKey())));
			}
		}
		return missing;
	}
}
