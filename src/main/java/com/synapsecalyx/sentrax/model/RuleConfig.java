package com.synapsecalyx.sentrax.model;

import java.time.LocalDateTime;

/** Persisted weight and enabled toggle for a registered fraud rule. */
public class RuleConfig {
    private String ruleName;
    private double weight;
    private boolean enabled;
    private String updatedBy;
    private LocalDateTime updatedAt;

    public RuleConfig() {
    }

    public RuleConfig(String ruleName, double weight, boolean enabled, String updatedBy, LocalDateTime updatedAt) {
        this.ruleName = ruleName;
        this.weight = weight;
        this.enabled = enabled;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    public String getRuleName() { return ruleName; }
    public void setRuleName(String ruleName) { this.ruleName = ruleName; }

    public double getWeight() { return weight; }
    public void setWeight(double weight) { this.weight = weight; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
