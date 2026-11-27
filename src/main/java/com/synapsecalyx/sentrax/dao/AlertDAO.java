package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.model.Alert;

import java.util.List;

public interface AlertDAO extends GenericDAO<Alert, Long> {
    List<Alert> findUnresolved();
    List<Alert> findResolved();
    List<Alert> findByTransactionId(long transactionId);
    void resolve(long alertId, String resolvedBy);
    void resolveByTransaction(long transactionId, String resolvedBy);
}
