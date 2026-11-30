package com.digithink.zsretail.store.erp.service;

/**
 * 3.6.0: what became of a ticket sent whole (TicketExportService, the job or the "invoice now" click): synchronized
 * (nothing more due), invoiced (with the ERP's number), already invoiced, queued (the ERP not reached: nothing sent, the
 * job does it later), uncertain (sent, no answer in time: it may be in the ERP), refused (the ERP's own text), busy (the
 * ticket is being sent by the other one), invalid (the ticket cannot be invoiced), not found. {@link #isError()}: what
 * the job counts as an error of its run (as before 3.6.0: a post that failed, an invoice that failed for a ticket already
 * in the ERP).
 */
public final class WholeTicketOutcome {

	/**
	 * ERP_CONFLICT (3.6.0): the ERP already held a ticket under this number with another total (erp_conflict_amount):
	 * never invoiced (its erpNo is not ours), not an error of the run, never asked again.
	 */
	public enum Kind {
		SYNCHRONIZED, INVOICED, ALREADY_INVOICED, QUEUED, UNCERTAIN, REFUSED, BUSY, INVALID, NOT_FOUND, ERP_CONFLICT
	}

	private final Kind kind;
	private final String ticketNumber;
	private final String erpNo;
	private final String invoiceNumber;
	private final String message;
	private final boolean error;
	/** 3.6.0, ERP_CONFLICT: the ERP's total and ours; null otherwise. */
	private final Double erpAmount;
	private final Double ourAmount;

	WholeTicketOutcome(Kind kind, String ticketNumber, String erpNo, String invoiceNumber, String message,
			boolean error) {
		this(kind, ticketNumber, erpNo, invoiceNumber, message, error, null, null);
	}

	private WholeTicketOutcome(Kind kind, String ticketNumber, String erpNo, String invoiceNumber, String message,
			boolean error, Double erpAmount, Double ourAmount) {
		this.kind = kind;
		this.ticketNumber = ticketNumber;
		this.erpNo = erpNo;
		this.invoiceNumber = invoiceNumber;
		this.message = message;
		this.error = error;
		this.erpAmount = erpAmount;
		this.ourAmount = ourAmount;
	}

	/** 3.6.0: the ticket the ERP holds under this number is not ours (its total and ours): not invoiced. */
	static WholeTicketOutcome erpConflict(String ticketNumber, String erpNo, Double erpAmount, Double ourAmount) {
		return new WholeTicketOutcome(Kind.ERP_CONFLICT, ticketNumber, erpNo, null, "Ticket " + ticketNumber
				+ " is already in the ERP with a different amount (ERP " + erpAmount + ", ours " + ourAmount
				+ "): it is not invoiced, check it in the ERP", false, erpAmount, ourAmount);
	}

	/** The same outcome, counted as an error of the job's run or not (only a failure ever is: queued, uncertain, refused). */
	WholeTicketOutcome countedAsError(boolean counted) {
		return new WholeTicketOutcome(kind, ticketNumber, erpNo, invoiceNumber, message, counted && isFailure(),
				erpAmount, ourAmount);
	}

	public Double getErpAmount() {
		return erpAmount;
	}

	public Double getOurAmount() {
		return ourAmount;
	}

	/** Queued, uncertain or refused: the ERP did not do it, or it is not known that it did. */
	public boolean isFailure() {
		return kind == Kind.QUEUED || kind == Kind.UNCERTAIN || kind == Kind.REFUSED;
	}

	public Kind getKind() {
		return kind;
	}

	public String getTicketNumber() {
		return ticketNumber;
	}

	public String getErpNo() {
		return erpNo;
	}

	public String getInvoiceNumber() {
		return invoiceNumber;
	}

	public String getMessage() {
		return message;
	}

	public boolean isError() {
		return error;
	}

	@Override
	public String toString() {
		return kind + (invoiceNumber != null ? " " + invoiceNumber : "") + (message != null ? ": " + message : "");
	}
}
