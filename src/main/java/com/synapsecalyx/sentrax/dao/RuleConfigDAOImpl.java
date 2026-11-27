package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.model.RuleConfig;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RuleConfigDAOImpl implements RuleConfigDAO {

    @Override
    public List<RuleConfig> findAll() {
        String sql = "SELECT * FROM fraud_rule_config ORDER BY rule_name";
        List<RuleConfig> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load rule configurations.", e);
        }
        return list;
    }

    @Override
    public Map<String, RuleConfig> findAllAsMap() {
        Map<String, RuleConfig> map = new HashMap<>();
        for (RuleConfig cfg : findAll()) {
            map.put(cfg.getRuleName(), cfg);
        }
        return map;
    }

    @Override
    public void saveOrUpdate(RuleConfig config) {
        String updateSql = "UPDATE fraud_rule_config SET weight = ?, enabled = ?, "
                + "threshold_value = ?, window_minutes = ?, updated_by = ?, updated_at = ? "
                + "WHERE rule_name = ?";
        String insertSql = "INSERT INTO fraud_rule_config "
                + "(rule_name, weight, enabled, threshold_value, window_minutes, updated_by, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)";
        Timestamp now = Timestamp.valueOf(config.getUpdatedAt() != null ? config.getUpdatedAt() : LocalDateTime.now());
        try (Connection conn = DBConnection.getConnection()) {
            try (PreparedStatement updatePs = conn.prepareStatement(updateSql)) {
                updatePs.setDouble(1, config.getWeight());
                updatePs.setBoolean(2, config.isEnabled());
                bindNullableDouble(updatePs, 3, config.getThresholdValue());
                bindNullableInt(updatePs, 4, config.getWindowMinutes());
                updatePs.setString(5, config.getUpdatedBy());
                updatePs.setTimestamp(6, now);
                updatePs.setString(7, config.getRuleName());
                if (updatePs.executeUpdate() > 0) {
                    return;
                }
            }
            try (PreparedStatement insertPs = conn.prepareStatement(insertSql)) {
                insertPs.setString(1, config.getRuleName());
                insertPs.setDouble(2, config.getWeight());
                insertPs.setBoolean(3, config.isEnabled());
                bindNullableDouble(insertPs, 4, config.getThresholdValue());
                bindNullableInt(insertPs, 5, config.getWindowMinutes());
                insertPs.setString(6, config.getUpdatedBy());
                insertPs.setTimestamp(7, now);
                insertPs.executeUpdate();
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save rule configuration for " + config.getRuleName(), e);
        }
    }

    private void bindNullableDouble(PreparedStatement ps, int idx, Double value) throws SQLException {
        if (value == null) {
            ps.setNull(idx, Types.DOUBLE);
        } else {
            ps.setDouble(idx, value);
        }
    }

    private void bindNullableInt(PreparedStatement ps, int idx, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(idx, Types.INTEGER);
        } else {
            ps.setInt(idx, value);
        }
    }

    private RuleConfig mapRow(ResultSet rs) throws SQLException {
        Timestamp updatedAt = rs.getTimestamp("updated_at");
        double rawThreshold = rs.getDouble("threshold_value");
        Double threshold = rs.wasNull() ? null : rawThreshold;
        int rawWindow = rs.getInt("window_minutes");
        Integer window = rs.wasNull() ? null : rawWindow;
        return new RuleConfig(
                rs.getString("rule_name"),
                rs.getDouble("weight"),
                rs.getBoolean("enabled"),
                threshold,
                window,
                rs.getString("updated_by"),
                updatedAt != null ? updatedAt.toLocalDateTime() : null
        );
    }
}
