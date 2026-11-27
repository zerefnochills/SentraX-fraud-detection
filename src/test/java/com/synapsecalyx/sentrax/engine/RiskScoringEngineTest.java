package com.synapsecalyx.sentrax.engine;

import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.model.Transaction;
import org.junit.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for {@link RiskScoringEngine}. These run against plain
 * Java objects only — no database required — since the DAO layer is
 * intentionally kept out of the scoring engine's dependencies.
 */
public class RiskScoringEngineTest {

    private final RiskScoringEngine engine = new RiskScoringEngine();

    @Test
    public void normalTransactionIsScoredSafe() {
        Customer customer = new Customer(1, "Test User", "t@example.com", "Noida", "DEV-1");
        List<Transaction> history = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            history.add(new Transaction(1, 500, "INR", "Local Store", "Noida", "DEV-1",
                    LocalDateTime.now().minusDays(i + 1)));
        }

        Transaction current = new Transaction(1, 600, "INR", "Local Store", "Noida", "DEV-1", LocalDateTime.now());

        RiskScoringEngine.ScoringResult result = engine.score(current, customer, history);

        assertEquals(RiskLevel.SAFE, result.getLevel());
    }

    @Test
    public void largeUnusualPurchaseFromNewLocationIsFlagged() {
        Customer customer = new Customer(2, "Test User 2", "t2@example.com", "Noida", "DEV-2");
        List<Transaction> history = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            history.add(new Transaction(2, 400, "INR", "Local Store", "Noida", "DEV-2",
                    LocalDateTime.now().minusDays(i + 1)));
        }

        Transaction current = new Transaction(2, 150000, "INR", "Unknown Merchant", "Unknown City",
                "DEV-999", LocalDateTime.now().withHour(2));

        RiskScoringEngine.ScoringResult result = engine.score(current, customer, history);

        assertTrue("Expected an elevated risk score for a large, unusual transaction", result.getScore() > 50);
        assertEquals(5, result.getEvaluations().size());
        assertTrue(result.getEvaluations().stream().anyMatch(RiskScoringEngine.RuleEvaluation::isTriggered));
    }

    @Test
    public void rapidBurstOfTransactionsRaisesVelocityScore() {
        Customer customer = new Customer(3, "Test User 3", "t3@example.com", "Delhi", "DEV-3");
        LocalDateTime now = LocalDateTime.now();
        List<Transaction> history = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            history.add(new Transaction(3, 400, "INR", "Store", "Delhi", "DEV-3", now.minusMinutes(i * 2)));
        }

        Transaction current = new Transaction(3, 400, "INR", "Store", "Delhi", "DEV-3", now);

        RiskScoringEngine.ScoringResult result = engine.score(current, customer, history);

        assertTrue("Expected the velocity rule to raise the risk score", result.getScore() > 0);
    }

    @Test
    public void dynamicRuleThresholdOverridesChangeAmountAndVelocitySensitivity() {
        Customer customer = new Customer(4, "Threshold User", "t4@example.com", "Noida", "DEV-4");
        LocalDateTime now = LocalDateTime.now().withHour(14);
        List<Transaction> history = Collections.singletonList(
                new Transaction(4, 1000, "INR", "Store", "Noida", "DEV-4", now.minusMinutes(15)));
        Transaction current = new Transaction(4, 12000, "INR", "Store", "Noida", "DEV-4", now);

        // Lower Amount Threshold hard ceiling to 10,000 and Velocity window to 20 minutes / safeCount 0.
        Map<String, RuleConfig> configs = Map.of(
                "Amount Threshold", new RuleConfig("Amount Threshold", 0.50, true, 10000.0, null, "admin", now),
                "Transaction Velocity", new RuleConfig("Transaction Velocity", 0.30, true, 0.0, 20, "admin", now));

        RiskScoringEngine.ScoringResult result = engine.score(current, customer, history, configs);

        assertTrue("Lowered hard ceiling and velocity window should elevate score", result.getScore() >= 55.0);
        assertEquals(RiskLevel.SUSPICIOUS, result.getLevel());
    }
}
