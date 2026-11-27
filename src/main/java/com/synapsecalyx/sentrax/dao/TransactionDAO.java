package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;

import java.util.List;

public interface TransactionDAO extends GenericDAO<Transaction, Long> {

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
}
