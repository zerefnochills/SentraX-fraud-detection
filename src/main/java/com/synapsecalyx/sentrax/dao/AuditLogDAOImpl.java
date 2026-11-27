package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.model.AuditLogEntry;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class AuditLogDAOImpl implements AuditLogDAO {

    @Override
    public void record(String actor, String action, String target, String details) {
        String sql = "INSERT INTO audit_log (actor, action, target, details, created_at) VALUES (?, ?, ?, ?, ?)";
        String safeActor = truncate(actor == null || actor.isBlank() ? "system" : actor, 50);
        String safeAction = truncate(action, 50);
        String safeTarget = truncate(target, 100);
        String safeDetails = truncate(details, 255);

        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, safeActor);
            ps.setString(2, safeAction);
            ps.setString(3, safeTarget);
            ps.setString(4, safeDetails);
            ps.setTimestamp(5, Timestamp.valueOf(LocalDateTime.now()));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to record audit log entry.", e);
        }
    }

    @Override
    public List<AuditLogEntry> findRecent(int limit) {
        String sql = "SELECT * FROM audit_log ORDER BY created_at DESC, id DESC LIMIT ?";
        List<AuditLogEntry> entries = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    AuditLogEntry entry = new AuditLogEntry();
                    entry.setId(rs.getLong("id"));
                    entry.setActor(rs.getString("actor"));
                    entry.setAction(rs.getString("action"));
                    entry.setTarget(rs.getString("target"));
                    entry.setDetails(rs.getString("details"));
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    if (createdAt != null) {
                        entry.setCreatedAt(createdAt.toLocalDateTime());
                    }
                    entries.add(entry);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load audit log entries.", e);
        }
        return entries;
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
