package com.digithink.zsretail.store.dto;

import java.util.List;

import com.digithink.zsretail.core.dto.report.SessionReportRowDTO;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.9.0: the answer of GET /report/sessions: its rows, and the sessions counted once each for the total line (several
 * cashiers may have sold in one session, "passation de caisse": the rows per cashier then add up to more).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SessionReportDTO {

	private List<SessionReportRowDTO> rows;
	private long totalSessions;
}
