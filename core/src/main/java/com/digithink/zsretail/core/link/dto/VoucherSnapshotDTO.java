package com.digithink.zsretail.core.link.dto;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md): a store's open vouchers when its "accepts the vouchers of
 * the other stores" switch turns on, sent until the head office acknowledges it (POST /ho/vouchers/snapshot). The list
 * is complete: a voucher of this store the head office holds as open, made before {@code takenAt} (store clock) and
 * missing from the list, is closed there.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class VoucherSnapshotDTO {

	/** When the store read its vouchers (store clock). */
	private LocalDateTime takenAt;

	private List<VoucherCopyDTO> vouchers = new ArrayList<>();

	/** The head office's acknowledgement: the vouchers received, and the ones of before it closed. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Answer {

		private Integer received;

		private Integer closed;
	}
}
