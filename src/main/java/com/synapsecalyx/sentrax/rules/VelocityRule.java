package com.synapsecalyx.sentrax.rules;

import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.model.Transaction;

import java.time.Duration;
import java.util.List;

/**
 * Flags a burst of transactions in a short window — a classic sign of a
 * stolen card being used rapidly before it gets blocked.
 */
public class VelocityRule extends AbstractFraudRule {

    private static final int DEFAULT_WINDOW_MINUTES = 10;
    private static final int DEFAULT_SAFE_COUNT = 2;

    public VelocityRule() {
        super("Transaction Velocity", 0.25);
    }

    @Override
    public double evaluate(Transaction transaction, Customer customer, List<Transaction> recentTransactions) {
        return evaluate(transaction, customer, recentTransactions, null);
    }

    @Override
    public double evaluate(Transaction transaction, Customer customer,
                           List<Transaction> recentTransactions, RuleConfig config) {
        int safeCount = (config != null && config.getThresholdValue() != null && config.getThresholdValue() >= 0)
                ? config.getThresholdValue().intValue()
                : DEFAULT_SAFE_COUNT;
        int windowMinutes = (config != null && config.getWindowMinutes() != null && config.getWindowMinutes() > 0)
                ? config.getWindowMinutes()
                : DEFAULT_WINDOW_MINUTES;

        Duration window = Duration.ofMinutes(windowMinutes);
        long countInWindow = recentTransactions.stream()
                .filter(t -> t != null && t.getTimestamp() != null
                        && Duration.between(t.getTimestamp(), transaction.getTimestamp()).abs().compareTo(window) <= 0)
                .count();

        if (countInWindow <= safeCount) {
            return 0.0;
        }
        double score = (countInWindow - safeCount) * 25.0;
        return Math.min(score, 100.0);
    }

    @Override
    public String describeViolation(Transaction transaction) {
        return "Multiple transactions were made within a short velocity window.";
    }
}
