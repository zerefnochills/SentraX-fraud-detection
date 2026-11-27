package com.synapsecalyx.sentrax.model;

import java.time.LocalDateTime;

/** Security and compliance audit trail entry. */
public class AuditLogEntry {
    private long id;
    private String actor;
    private String action;
    private String target;
    private String details;
    private LocalDateTime createdAt;

    public AuditLogEntry() {
        this.createdAt = LocalDateTime.now();
    }

    public AuditLogEntry(String actor, String action, String target, String details) {
        this();
        this.actor = actor;
        this.action = action;
        this.target = target;
        this.details = details;
    }

    public long getId() { return id; }
    public void setId(long id) { this.id = id; }

    public String getActor() { return actor; }
    public void setActor(String actor) { this.actor = actor; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public String getTarget() { return target; }
    public void setTarget(String target) { this.target = target; }

    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
