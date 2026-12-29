package com.digithink.zsretail.core.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The home cards of the day. 3.13.0, a store: without the right "Voir montants session", while a session of the day is
 * not finally closed, the two amounts are not sent (null) and amountsHidden is true; the counts stay. A headoffice sends
 * its answer as before, without amountsHidden.
 */
public class DashboardTodayDTO {

    private long todaySalesCount;
    private Double todaySalesAmount;
    private long openSessionsCount;
    private long todayReturnsCount;
    private Double todayReturnsAmount;
    private long pendingTicketsCount;

    /** True when the two amounts were not sent; absent from the answer otherwise. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean amountsHidden;

    public DashboardTodayDTO() {}

    public DashboardTodayDTO(long todaySalesCount, double todaySalesAmount,
                              long openSessionsCount,
                              long todayReturnsCount, double todayReturnsAmount,
                              long pendingTicketsCount) {
        this.todaySalesCount = todaySalesCount;
        this.todaySalesAmount = todaySalesAmount;
        this.openSessionsCount = openSessionsCount;
        this.todayReturnsCount = todayReturnsCount;
        this.todayReturnsAmount = todayReturnsAmount;
        this.pendingTicketsCount = pendingTicketsCount;
    }

    public long getTodaySalesCount() { return todaySalesCount; }
    public void setTodaySalesCount(long todaySalesCount) { this.todaySalesCount = todaySalesCount; }

    public Double getTodaySalesAmount() { return todaySalesAmount; }
    public void setTodaySalesAmount(Double todaySalesAmount) { this.todaySalesAmount = todaySalesAmount; }

    public long getOpenSessionsCount() { return openSessionsCount; }
    public void setOpenSessionsCount(long openSessionsCount) { this.openSessionsCount = openSessionsCount; }

    public long getTodayReturnsCount() { return todayReturnsCount; }
    public void setTodayReturnsCount(long todayReturnsCount) { this.todayReturnsCount = todayReturnsCount; }

    public Double getTodayReturnsAmount() { return todayReturnsAmount; }
    public void setTodayReturnsAmount(Double todayReturnsAmount) { this.todayReturnsAmount = todayReturnsAmount; }

    public long getPendingTicketsCount() { return pendingTicketsCount; }
    public void setPendingTicketsCount(long pendingTicketsCount) { this.pendingTicketsCount = pendingTicketsCount; }

    public Boolean getAmountsHidden() { return amountsHidden; }
    public void setAmountsHidden(Boolean amountsHidden) { this.amountsHidden = amountsHidden; }
}
