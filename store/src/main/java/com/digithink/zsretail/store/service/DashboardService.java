package com.digithink.zsretail.store.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.dto.DashboardTodayDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * The home cards of a store: the tickets and returns of today, the open sessions, the pending tickets. 3.13.0: the two
 * amounts follow the rule of "Voir montants session" ({@link SessionAmounts#dayHidden}), as Caisse en direct does:
 * without the right, while a session of the day is not finally closed, they are not sent; the counts stay.
 */
@Service
public class DashboardService {

    @Autowired
    private SalesHeaderRepository salesHeaderRepository;

    @Autowired
    private ReturnHeaderRepository returnHeaderRepository;

    @Autowired
    private CashierSessionRepository cashierSessionRepository;

    @Autowired
    private CurrentUserProvider currentUserProvider;

    public DashboardTodayDTO getTodayStats() {
        LocalDateTime startOfDay = LocalDate.now().atStartOfDay();
        LocalDateTime endOfDay = startOfDay.plusDays(1);

        // Today's completed sales
        List<SalesHeader> todaySales = salesHeaderRepository
                .findBySalesDateBetweenAndStatus(startOfDay, endOfDay, TransactionStatus.COMPLETED);
        long todaySalesCount = todaySales.size();
        double todaySalesAmount = todaySales.stream()
                .mapToDouble(s -> s.getTotalAmount() != null ? s.getTotalAmount() : 0.0)
                .sum();

        // Currently open sessions
        List<CashierSession> openSessions = cashierSessionRepository.findByStatus(SessionStatus.OPENED);
        long openSessionsCount = openSessions.size();

        // Today's returns (completed returns created today)
        List<ReturnHeader> todayReturns = returnHeaderRepository.findByCreatedAtAfter(startOfDay);
        long todayReturnsCount = todayReturns.size();
        double todayReturnsAmount = todayReturns.stream()
                .mapToDouble(r -> r.getTotalReturnAmount() != null ? r.getTotalReturnAmount() : 0.0)
                .sum();

        // Pending (saved) tickets
        long pendingTicketsCount = salesHeaderRepository.findByStatus(TransactionStatus.PENDING).size();

        DashboardTodayDTO stats = new DashboardTodayDTO(
                todaySalesCount, todaySalesAmount,
                openSessionsCount,
                todayReturnsCount, todayReturnsAmount,
                pendingTicketsCount
        );

        // 3.13.0: the day's sessions are those of its tickets and returns, and the sessions open now
        List<SessionStatus> daySessions = new ArrayList<>();
        openSessions.forEach(session -> daySessions.add(session.getStatus()));
        todaySales.stream().map(SalesHeader::getCashierSession).filter(session -> session != null)
                .forEach(session -> daySessions.add(session.getStatus()));
        todayReturns.stream().map(ReturnHeader::getCashierSession).filter(session -> session != null)
                .forEach(session -> daySessions.add(session.getStatus()));
        if (SessionAmounts.dayHidden(SessionAmounts.visible(currentUserProvider), daySessions)) {
            stats.setTodaySalesAmount(null);
            stats.setTodayReturnsAmount(null);
            stats.setAmountsHidden(true);
        }
        return stats;
    }
}
