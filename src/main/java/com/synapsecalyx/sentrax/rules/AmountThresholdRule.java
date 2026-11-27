package com.synapsecalyx.sentrax.rules;

import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.model.Transaction;

import java.util.List;

/**
 * Flags transactions that are unusually large compared to the
 * customer's own recent average spend, or exceed the configured hard ceiling.
 */
public class AmountThresholdRule extends AbstractFraudRule {

    private static final double DEFAULT_HARD_CEILING = 200_000.0;

    public AmountThresholdRule() {
        super("Amount Threshold", 0.30);
    }

    @Override
    public double evaluate(Transaction transaction, Customer customer, List<Transaction> recentTransactions) {
        return evaluate(transaction, customer, recentTransactions, null);
    }

    @Override
    public double evaluate(Transaction transaction, Customer customer,
                           List<Transaction> recentTransactions, RuleConfig config) {
        double hardCeiling = (config != null && config.getThresholdValue() != null && config.getThresholdValue() > 0)
                ? config.getThresholdValue()
                : DEFAULT_HARD_CEILING;

        if (transaction.getAmount() >= hardCeiling) {
            return 100.0;
        }

        double averageSpend = recentTransactions.stream()
                .mapToDouble(Transaction::getAmount)
                .average()
                .orElse(transaction.getAmount());

        if (averageSpend <= 0) {
            return 0.0;
        }

        double ratio = transaction.getAmount() / averageSpend;
        if (ratio <= 2.0) {
            return 0.0;
        }
        double score = ((ratio - 2.0) / 8.0) * 100.0;
        return Math.min(score, 100.0);
    }

    @Override
    public String describeViolation(Transaction transaction) {
        return String.format("Amount %.2f is far above this customer's typical spend.", transaction.getAmount());
    }
}
