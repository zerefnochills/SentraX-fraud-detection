package com.synapsecalyx.sentrax.rules;

import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.model.Transaction;

import java.util.List;

/**
 * Flags transactions made very late at night or very early morning — a
 * weak but useful signal when combined with other rules.
 */
public class OddHourRule extends AbstractFraudRule {

    private static final int DEFAULT_START_HOUR = 1;
    private static final int DEFAULT_END_HOUR = 4;

    public OddHourRule() {
        super("Odd Hour", 0.10);
    }

    @Override
    public double evaluate(Transaction transaction, Customer customer, List<Transaction> recentTransactions) {
        return evaluate(transaction, customer, recentTransactions, null);
    }

    @Override
    public double evaluate(Transaction transaction, Customer customer,
                           List<Transaction> recentTransactions, RuleConfig config) {
        int startHour = (config != null && config.getThresholdValue() != null)
                ? Math.max(0, Math.min(23, config.getThresholdValue().intValue()))
                : DEFAULT_START_HOUR;
        int endHour = (config != null && config.getWindowMinutes() != null)
                ? Math.max(0, Math.min(23, config.getWindowMinutes()))
                : DEFAULT_END_HOUR;

        int hour = transaction.getTimestamp().getHour();
        boolean inWindow = startHour <= endHour
                ? (hour >= startHour && hour <= endHour)
                : (hour >= startHour || hour <= endHour);
        return inWindow ? 40.0 : 0.0;
    }

    @Override
    public String describeViolation(Transaction transaction) {
        return "Transaction occurred at an unusual hour (" + transaction.getTimestamp().toLocalTime() + ").";
    }
}
