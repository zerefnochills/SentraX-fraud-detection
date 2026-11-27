package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.model.Customer;

public interface CustomerDAO extends GenericDAO<Customer, Long> {
    void updateRiskTier(long customerId, Customer.RiskTier riskTier);
}
