package com.synapsecalyx.sentrax.engine;

import com.synapsecalyx.sentrax.exception.FraudDetectionException;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.rules.AmountThresholdRule;
import com.synapsecalyx.sentrax.rules.FraudRule;
import com.synapsecalyx.sentrax.rules.LocationMismatchRule;
import com.synapsecalyx.sentrax.rules.NewDeviceRule;
import com.synapsecalyx.sentrax.rules.OddHourRule;
import com.synapsecalyx.sentrax.rules.VelocityRule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Combines every registered {@link FraudRule} into a single weighted
 * risk score for a transaction. New rules are added by appending to the
 * list in the constructor — this class never needs to change, which is
 * the Open/Closed half of good OOP design; polymorphism does the rest,
 * since every rule is called through the same {@code FraudRule}
 * interface regardless of its concrete type.
 */
public class RiskScoringEngine {

    private static final double TRIGGER_THRESHOLD = 40.0;
    private final List<FraudRule> rules;

    public RiskScoringEngine() {
        this.rules = new ArrayList<>();
        rules.add(new AmountThresholdRule());
        rules.add(new VelocityRule());
        rules.add(new LocationMismatchRule());
        rules.add(new OddHourRule());
        rules.add(new NewDeviceRule());
    }

    /** Lets tests or callers supply a custom rule set. */
    public RiskScoringEngine(List<FraudRule> rules) {
        this.rules = new ArrayList<>(rules);
    }

    public List<FraudRule> getRules() {
        return Collections.unmodifiableList(rules);
    }

    /**
     * Scores the transaction and returns the aggregate score, risk level,
     * triggered rules, and per-rule breakdown evaluations.
     */
    public ScoringResult score(Transaction transaction, Customer customer, List<Transaction> recentTransactions) {
        return score(transaction, customer, recentTransactions, Collections.emptyMap());
    }

    /**
     * Scores the transaction using dynamic {@link RuleConfig} overrides when present.
     */
    public ScoringResult score(Transaction transaction, Customer customer,
                               List<Transaction> recentTransactions, Map<String, RuleConfig> ruleConfigs) {
        if (transaction == null || customer == null) {
            throw new FraudDetectionException("Transaction and customer must not be null.");
        }

        Map<String, RuleConfig> configs = ruleConfigs == null ? Collections.emptyMap() : ruleConfigs;
        List<Transaction> safeHistory = recentTransactions == null ? Collections.emptyList() : recentTransactions;
        double weightedTotal = 0.0;
        List<FraudRule> triggered = new ArrayList<>();
        List<RuleEvaluation> evaluations = new ArrayList<>();

        for (FraudRule rule : rules) {
            RuleConfig cfg = configs.get(rule.getName());
            boolean enabled = cfg == null || cfg.isEnabled();
            double effectiveWeight = cfg != null ? cfg.getWeight() : rule.getWeight();

            if (!enabled) {
                evaluations.add(new RuleEvaluation(
                        rule.getName(), effectiveWeight, 0.0, 0.0, false, "Disabled by administrator"));
                continue;
            }

            double ruleScore;
            try {
                ruleScore = rule.evaluate(transaction, customer, safeHistory, cfg);
            } catch (RuntimeException ex) {
                throw new FraudDetectionException("Rule '" + rule.getName() + "' failed to evaluate.", ex);
            }
            double weightedContribution = ruleScore * effectiveWeight;
            weightedTotal += weightedContribution;

            boolean ruleTriggered = ruleScore >= TRIGGER_THRESHOLD;
            if (ruleTriggered) {
                triggered.add(rule);
            }
            String explanation = ruleTriggered ? rule.describeViolation(transaction) : "Within normal baseline";
            evaluations.add(new RuleEvaluation(
                    rule.getName(),
                    effectiveWeight,
                    ruleScore,
                    weightedContribution,
                    ruleTriggered,
                    explanation));
        }

        double finalScore = Math.min(weightedTotal, 100.0);
        RiskLevel level = RiskLevel.fromScore(finalScore);

        return new ScoringResult(
                finalScore,
                level,
                Collections.unmodifiableList(triggered),
                Collections.unmodifiableList(evaluations));
    }

    /** Immutable per-rule scoring breakdown for auditability and UI explainability. */
    public static final class RuleEvaluation {
        private final String ruleName;
        private final double weight;
        private final double rawScore;
        private final double weightedScore;
        private final boolean triggered;
        private final String explanation;

        public RuleEvaluation(String ruleName, double weight, double rawScore,
                              double weightedScore, boolean triggered, String explanation) {
            this.ruleName = ruleName;
            this.weight = weight;
            this.rawScore = rawScore;
            this.weightedScore = weightedScore;
            this.triggered = triggered;
            this.explanation = explanation;
        }

        public String getRuleName() { return ruleName; }
        public double getWeight() { return weight; }
        public double getRawScore() { return rawScore; }
        public double getWeightedScore() { return weightedScore; }
        public boolean isTriggered() { return triggered; }
        public String getExplanation() { return explanation; }
    }

    /** Immutable result of a scoring pass: score, derived level, triggered rules, and rule breakdown. */
    public static final class ScoringResult {
        private final double score;
        private final RiskLevel level;
        private final List<FraudRule> triggeredRules;
        private final List<RuleEvaluation> evaluations;

        public ScoringResult(double score, RiskLevel level, List<FraudRule> triggeredRules) {
            this(score, level, triggeredRules, Collections.emptyList());
        }

        public ScoringResult(double score, RiskLevel level, List<FraudRule> triggeredRules,
                             List<RuleEvaluation> evaluations) {
            this.score = score;
            this.level = level;
            this.triggeredRules = triggeredRules;
            this.evaluations = evaluations;
        }

        public double getScore() { return score; }
        public RiskLevel getLevel() { return level; }
        public List<FraudRule> getTriggeredRules() { return triggeredRules; }
        public List<RuleEvaluation> getEvaluations() { return evaluations; }
    }
}
