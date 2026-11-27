package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;

import java.time.LocalDate;
import java.util.List;

public interface TransactionDAO extends GenericDAO<Transaction, Long> {

    /** Daily risk-level breakdown for time-series trend visualization. */
    final class DailyRiskSummary {
        private final LocalDate date;
        private final int safeCount;
        private final int suspiciousCount;
        private final int fraudCount;

        public DailyRiskSummary(LocalDate date, int safeCount, int suspiciousCount, int fraudCount) {
            this.date = date;
            this.safeCount = safeCount;
            this.suspiciousCount = suspiciousCount;
            this.fraudCount = fraudCount;
        }

        public LocalDate getDate() { return date; }
        public int getSafeCount() { return safeCount; }
        public int getSuspiciousCount() { return suspiciousCount; }
        public int getFraudCount() { return fraudCount; }
        public int getTotalCount() { return safeCount + suspiciousCount + fraudCount; }
    }

    /** Aggregate spend and footprint metrics for Customer 360. */
    final class CustomerBaseline {
        private final int txCount;
        private final double avgSpend;
        private final double maxSpend;
        private final int distinctLocations;
        private final int distinctDevices;

        public CustomerBaseline(int txCount, double avgSpend, double maxSpend,
                                int distinctLocations, int distinctDevices) {
            this.txCount = txCount;
            this.avgSpend = avgSpend;
            this.maxSpend = maxSpend;
            this.distinctLocations = distinctLocations;
            this.distinctDevices = distinctDevices;
        }

        public int getTxCount() { return txCount; }
        public double getAvgSpend() { return avgSpend; }
        public double getMaxSpend() { return maxSpend; }
        public int getDistinctLocations() { return distinctLocations; }
        public int getDistinctDevices() { return distinctDevices; }
    }

    /** Most recent transactions for one customer, newest first, used by the rule engine. */
    List<Transaction> findRecentByCustomer(long customerId, int limit);

    /** All transactions currently flagged as fraud, for the alerts dashboard. */
    List<Transaction> findFlagged();

    /** Filtered, paginated transactions ordered newest-first. */
    List<Transaction> findFiltered(RiskLevel riskLevel, Transaction.Status status,
                                   String query, int limit, int offset);

    /** Total matching transactions for pagination. */
    int countFiltered(RiskLevel riskLevel, Transaction.Status status, String query);

    /** Updates analyst case disposition and audit metadata for a transaction. */
    void updateDisposition(long transactionId, Transaction.Status status,
                           String reviewedBy, String resolutionNote);

    /** Daily transaction counts grouped by risk level for the trailing {@code days}. */
    List<DailyRiskSummary> findDailyRiskSummary(int days);

    /** Aggregated spending and device/location diversity baseline for one customer. */
    CustomerBaseline summarizeCustomerBaseline(long customerId);
}
