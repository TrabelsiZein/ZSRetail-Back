package com.digithink.zsretail.store.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.dto.report.LoyaltyReportRowDTO;
import com.digithink.zsretail.core.dto.report.PromotionReportRowDTO;
import com.digithink.zsretail.core.dto.report.PurchaseReportRowDTO;
import com.digithink.zsretail.core.dto.report.SalesReportRowDTO;
import com.digithink.zsretail.store.dto.SessionReportDTO;
import com.digithink.zsretail.store.service.SalesReportService;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * The store's reports: sales, purchases, loyalty, promotions, sessions, under report/ as before. Code cleanup step 5:
 * were in ReportAPI, which keeps the stock reports (a head office shows them too).
 */
@RestController
@RequestMapping("report")
@RequiredArgsConstructor
@Log4j2
public class SalesReportAPI {

    private final SalesReportService reportService;

    @GetMapping("/sales")
    public ResponseEntity<?> getSalesReport(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "ITEM") String groupBy) {
        try {
            List<SalesReportRowDTO> data = reportService.getSalesReport(dateFrom, dateTo, groupBy);
            return ResponseEntity.ok(data);
        } catch (Exception e) {
            log.error("Error generating sales report", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/purchases")
    public ResponseEntity<?> getPurchaseReport(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "ITEM") String groupBy) {
        try {
            List<PurchaseReportRowDTO> data = reportService.getPurchaseReport(dateFrom, dateTo, groupBy);
            return ResponseEntity.ok(data);
        } catch (Exception e) {
            log.error("Error generating purchase report", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/loyalty")
    public ResponseEntity<?> getLoyaltyReport(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "MEMBER") String groupBy,
            @RequestParam(required = false) String transactionType) {
        try {
            List<LoyaltyReportRowDTO> data = reportService.getLoyaltyReport(dateFrom, dateTo, groupBy, transactionType);
            return ResponseEntity.ok(data);
        } catch (Exception e) {
            log.error("Error generating loyalty report", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/promotions")
    public ResponseEntity<?> getPromotionReport(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo) {
        try {
            List<PromotionReportRowDTO> data = reportService.getPromotionReport(dateFrom, dateTo);
            return ResponseEntity.ok(data);
        } catch (Exception e) {
            log.error("Error generating promotion report", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/sessions")
    public ResponseEntity<?> getSessionReport(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "CASHIER") String groupBy) {
        try {
            return ResponseEntity.ok(new SessionReportDTO(reportService.getSessionReport(dateFrom, dateTo, groupBy),
                    reportService.countSessions(dateFrom, dateTo)));
        } catch (Exception e) {
            log.error("Error generating session report", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }
}
