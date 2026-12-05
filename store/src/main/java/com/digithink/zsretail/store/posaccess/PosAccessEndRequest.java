package com.digithink.zsretail.store.posaccess;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0, "Gestion" from a POS machine, step B4: the body of POST /pos-access/end. {@code reason}: why the visit ends
 * (PosAccessEvents: MANUAL, IDLE, EXPIRED, REOPENED; absent or anything else is kept as UNKNOWN, never as typed).
 */
@Getter
@Setter
@NoArgsConstructor
public class PosAccessEndRequest {

	private String reason;

	public PosAccessEndRequest(String reason) {
		this.reason = reason;
	}
}
