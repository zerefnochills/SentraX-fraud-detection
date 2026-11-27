package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class TransactionDAOImpl implements TransactionDAO {

    @Override
    public Transaction save(Transaction t) {
        String sql = "INSERT INTO transaction "
                + "(customer_id, amount, currency, merchant, location, device_id, txn_time, status, risk_score, risk_level) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {

            ps.setLong(1, t.getCustomerId());
            ps.setDouble(2, t.getAmount());
            ps.setString(3, t.getCurrency());
            ps.setString(4, t.getMerchant());
            ps.setString(5, t.getLocation());
            ps.setString(6, t.getDeviceId());
            ps.setTimestamp(7, Timestamp.valueOf(t.getTimestamp()));
            ps.setString(8, t.getStatus().name());
            ps.setDouble(9, t.getRiskScore());
            ps.setString(10, t.getRiskLevel().name());
            ps.executeUpdate();

            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    t.setId(keys.getLong(1));
                }
            }
            return t;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save transaction.", e);
        }
    }

    @Override
    public Optional<Transaction> findById(Long id) {
        String sql = "SELECT * FROM transaction WHERE id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load transaction " + id, e);
        }
    }

    @Override
    public List<Transaction> findAll() {
        return query("SELECT * FROM transaction ORDER BY txn_time DESC", ps -> { });
    }

    @Override
    public List<Transaction> findRecentByCustomer(long customerId, int limit) {
        return query("SELECT * FROM transaction WHERE customer_id = ? ORDER BY txn_time DESC LIMIT ?", ps -> {
            ps.setLong(1, customerId);
            ps.setInt(2, limit);
        });
    }

    @Override
    public List<Transaction> findFlagged() {
        return query("SELECT * FROM transaction WHERE status = 'FLAGGED' ORDER BY txn_time DESC", ps -> { });
    }

    @Override
    public List<Transaction> findFiltered(RiskLevel riskLevel, Transaction.Status status,
                                          String queryText, int limit, int offset) {
        FilterClause filter = buildFilterClause(riskLevel, status, queryText);
        String sql = "SELECT t.* FROM transaction t "
                + "LEFT JOIN customer c ON t.customer_id = c.id "
                + filter.whereSql
                + " ORDER BY t.txn_time DESC, t.id DESC LIMIT ? OFFSET ?";
        return query(sql, ps -> {
            int idx = bindFilterParams(ps, filter);
            ps.setInt(idx++, limit);
            ps.setInt(idx, offset);
        });
    }

    @Override
    public int countFiltered(RiskLevel riskLevel, Transaction.Status status, String queryText) {
        FilterClause filter = buildFilterClause(riskLevel, status, queryText);
        String sql = "SELECT COUNT(*) FROM transaction t "
                + "LEFT JOIN customer c ON t.customer_id = c.id "
                + filter.whereSql;
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            bindFilterParams(ps, filter);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to count filtered transactions.", e);
        }
    }

    @Override
    public void updateDisposition(long transactionId, Transaction.Status status,
                                  String reviewedBy, String resolutionNote) {
        String sql = "UPDATE transaction SET status = ?, reviewed_by = ?, reviewed_at = ?, resolution_note = ? "
                + "WHERE id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setString(2, reviewedBy);
            ps.setTimestamp(3, Timestamp.valueOf(LocalDateTime.now()));
            ps.setString(4, resolutionNote);
            ps.setLong(5, transactionId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update disposition for transaction " + transactionId, e);
        }
    }

    @Override
    public List<DailyRiskSummary> findDailyRiskSummary(int days) {
        int windowDays = Math.max(1, days);
        LocalDate startDate = LocalDate.now().minusDays(windowDays - 1L);
        Map<LocalDate, int[]> buckets = new LinkedHashMap<>();
        for (int i = 0; i < windowDays; i++) {
            buckets.put(startDate.plusDays(i), new int[3]);
        }

        String sql = "SELECT CAST(txn_time AS DATE) AS day_bucket, risk_level, COUNT(*) AS cnt "
                + "FROM transaction WHERE txn_time >= ? "
                + "GROUP BY CAST(txn_time AS DATE), risk_level ORDER BY day_bucket ASC";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(startDate.atStartOfDay()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Date d = rs.getDate("day_bucket");
                    if (d == null) continue;
                    int[] counts = buckets.get(d.toLocalDate());
                    if (counts == null) continue;
                    RiskLevel level = RiskLevel.valueOf(rs.getString("risk_level"));
                    counts[level.ordinal()] += rs.getInt("cnt");
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to compute daily risk summary.", e);
        }

        List<DailyRiskSummary> result = new ArrayList<>(buckets.size());
        for (Map.Entry<LocalDate, int[]> entry : buckets.entrySet()) {
            int[] c = entry.getValue();
            result.add(new DailyRiskSummary(entry.getKey(), c[0], c[1], c[2]));
        }
        return result;
    }

    @Override
    public CustomerBaseline summarizeCustomerBaseline(long customerId) {
        String sql = "SELECT COUNT(*) AS tx_count, COALESCE(AVG(amount), 0) AS avg_spend, "
                + "COALESCE(MAX(amount), 0) AS max_spend, "
                + "COUNT(DISTINCT location) AS distinct_locations, "
                + "COUNT(DISTINCT device_id) AS distinct_devices "
                + "FROM transaction WHERE customer_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new CustomerBaseline(
                            rs.getInt("tx_count"),
                            rs.getDouble("avg_spend"),
                            rs.getDouble("max_spend"),
                            rs.getInt("distinct_locations"),
                            rs.getInt("distinct_devices"));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to summarize baseline for customer " + customerId, e);
        }
        return new CustomerBaseline(0, 0.0, 0.0, 0, 0);
    }

    @Override
    public void deleteById(Long id) {
        String sql = "DELETE FROM transaction WHERE id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to delete transaction " + id, e);
        }
    }

    private FilterClause buildFilterClause(RiskLevel riskLevel, Transaction.Status status, String queryText) {
        StringBuilder where = new StringBuilder("WHERE 1=1");
        List<String> params = new ArrayList<>();
        if (riskLevel != null) {
            where.append(" AND t.risk_level = ?");
            params.add(riskLevel.name());
        }
        if (status != null) {
            where.append(" AND t.status = ?");
            params.add(status.name());
        }
        if (queryText != null && !queryText.isBlank()) {
            String pattern = "%" + queryText.trim().toLowerCase() + "%";
            where.append(" AND (LOWER(COALESCE(t.merchant, '')) LIKE ? "
                    + "OR LOWER(COALESCE(t.location, '')) LIKE ? "
                    + "OR LOWER(COALESCE(t.device_id, '')) LIKE ? "
                    + "OR LOWER(COALESCE(c.full_name, '')) LIKE ?)");
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        return new FilterClause(where.toString(), params);
    }

    private int bindFilterParams(PreparedStatement ps, FilterClause filter) throws SQLException {
        int idx = 1;
        for (String param : filter.params) {
            ps.setString(idx++, param);
        }
        return idx;
    }

    @FunctionalInterface
    private interface PreparedStatementBinder {
        void bind(PreparedStatement ps) throws SQLException;
    }

    private static final class FilterClause {
        private final String whereSql;
        private final List<String> params;

        private FilterClause(String whereSql, List<String> params) {
            this.whereSql = whereSql;
            this.params = params;
        }
    }

    private List<Transaction> query(String sql, PreparedStatementBinder binder) {
        List<Transaction> results = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            binder.bind(ps);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    results.add(mapRow(rs));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to query transactions.", e);
        }
        return results;
    }

    private Transaction mapRow(ResultSet rs) throws SQLException {
        Transaction t = new Transaction();
        t.setId(rs.getLong("id"));
        t.setCustomerId(rs.getLong("customer_id"));
        t.setAmount(rs.getDouble("amount"));
        t.setCurrency(rs.getString("currency"));
        t.setMerchant(rs.getString("merchant"));
        t.setLocation(rs.getString("location"));
        t.setDeviceId(rs.getString("device_id"));
        t.setTimestamp(rs.getTimestamp("txn_time").toLocalDateTime());
        t.setStatus(Transaction.Status.valueOf(rs.getString("status")));
        t.setRiskScore(rs.getDouble("risk_score"));
        t.setRiskLevel(RiskLevel.valueOf(rs.getString("risk_level")));
        t.setReviewedBy(rs.getString("reviewed_by"));
        Timestamp reviewedAt = rs.getTimestamp("reviewed_at");
        if (reviewedAt != null) {
            t.setReviewedAt(reviewedAt.toLocalDateTime());
        }
        t.setResolutionNote(rs.getString("resolution_note"));
        return t;
    }
}
