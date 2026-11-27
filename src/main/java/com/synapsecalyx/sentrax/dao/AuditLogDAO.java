package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.model.AuditLogEntry;

import java.util.List;

public interface AuditLogDAO {
    void record(String actor, String action, String target, String details);
    List<AuditLogEntry> findRecent(int limit);
}
