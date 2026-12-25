package com.digithink.zsretail.store.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 3, part 3b (docs/roadmap/exchange.md): the last number given in a series of the store, one row
 * per series ({@code VOU}, the vouchers numbered while the store takes part in the vouchers between
 * stores; 3.12.0: {@code VND}, the seller cards, without a month), with the month it counts. A number is taken by adding 1 to the row in the transaction that saves the
 * document (as event_log_sequence): the row stays locked until it ends, two documents never get the same number, and a
 * document not saved gives its number back. A new month starts again at 1 (store.service.VoucherNumbers).
 */
@Entity
@Table(name = "number_counter",
		uniqueConstraints = @UniqueConstraint(name = "uk_number_counter_code", columnNames = "code"))
@Data
@NoArgsConstructor
public class NumberCounter {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** The series, e.g. VOU. */
	@Column(name = "code", nullable = false, length = 20)
	private String code;

	/** The month the last value counts, yyyyMM; empty before the first number. */
	@Column(name = "counter_month", nullable = false, length = 6)
	private String counterMonth;

	@Column(name = "last_value", nullable = false)
	private long lastValue;

	public NumberCounter(String code, String counterMonth, long lastValue) {
		this.code = code;
		this.counterMonth = counterMonth;
		this.lastValue = lastValue;
	}
}
