package com.digithink.zsretail.core.link.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 3, part 3c: the body of POST /ho/vouchers/{number}/hold (the sale's number and the amount paid
 * with the voucher) and /release (the sale's number alone). The using store is the caller (its key), so a hold is keyed
 * (using store, sale number, voucher): sent again, it is the same hold.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
public class VoucherUseRequestDTO {

	private String salesNumber;

	private Double amount;
}
