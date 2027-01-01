package com.digithink.zsretail.headoffice.paymentmethod;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;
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

	/**
	 * 3.14.0: the methods switched off in the list that the stores really use, a row for each with its payments, its old codes
	 * included: a store that receives the list switches them off too.
	 */
	public List<Missing> usedAmong(Collection<PaymentMethodListDTO.Method> switchedOff) {
		if (switchedOff.isEmpty()) {
			return new ArrayList<>();
		}
		Set<String> used = HoConventionPaymentMethodSource.codesUsed(jdbc).keySet();
		List<Missing> found = new ArrayList<>();
		for (PaymentMethodListDTO.Method method : switchedOff) {
			long payments = 0;
			LocalDateTime last = null;
			for (String code : used) {
				if (codesOf(method).noneMatch(own -> PaymentMethodOldCodes.same(own, code))) {
					continue;
				}
				payments += jdbc.queryForObject(COUNT, Long.class, code);
				LocalDateTime date = jdbc.queryForObject(LAST_DATE, LocalDateTime.class, code);
				last = last == null || date != null && date.isAfter(last) ? date : last;
			}
			if (payments > 0) {
				found.add(new Missing(method.getCode(), method.getName(), payments, last));
			}
		}
		return found;
	}

	/** The code of a method and the ones it had before. */
	static Stream<String> codesOf(PaymentMethodListDTO.Method method) {
		return Stream.concat(Stream.of(method.getCode()), method.getOldCodes() == null ? Stream.empty() : method.getOldCodes().stream());
	}
}
