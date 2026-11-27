<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.AppUser, com.synapsecalyx.sentrax.model.AuditLogEntry, com.synapsecalyx.sentrax.model.RuleConfig, com.synapsecalyx.sentrax.rules.FraudRule, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List, java.util.Map, java.time.format.DateTimeFormatter" %>
<%
    DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    List<AppUser> users = (List<AppUser>) request.getAttribute("users");
    List<FraudRule> rules = (List<FraudRule>) request.getAttribute("rules");
    Map<String, RuleConfig> ruleConfigs = (Map<String, RuleConfig>) request.getAttribute("ruleConfigs");
    List<AuditLogEntry> auditLogs = (List<AuditLogEntry>) request.getAttribute("auditLogs");
    AppUser current = (AppUser) session.getAttribute("currentUser");
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Admin Console</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Admin Console</h2>
    </div>

    <% if (request.getAttribute("error") != null) { %>
        <p class="error-text"><%= HtmlUtil.escape(request.getAttribute("error")) %></p>
    <% } %>

    <div class="panel-row">
        <div>
            <section class="panel">
                <h3>Users (<%= users.size() %>)</h3>
                <div class="table-scroll">
                    <table>
                        <thead>
                        <tr><th>Username</th><th>Full Name</th><th>Role</th><th>Action</th></tr>
                        </thead>
                        <tbody>
                        <% for (AppUser u : users) { %>
                            <tr>
                                <td><strong><%= HtmlUtil.escape(u.getUsername()) %></strong></td>
                                <td><%= HtmlUtil.escape(u.getFullName()) %></td>
                                <td><span class="badge badge-neutral"><%= HtmlUtil.escape(u.getRole().name()) %></span></td>
                                <td>
                                    <% if (current != null && u.getId() != current.getId()) { %>
                                        <form method="post" action="<%= request.getContextPath() %>/admin/users">
                                            <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                                            <input type="hidden" name="action" value="delete">
                                            <input type="hidden" name="userId" value="<%= u.getId() %>">
                                            <button type="submit" class="btn-inline btn-danger">Remove</button>
                                        </form>
                                    <% } else { %>
                                        <span class="hint">Current session</span>
                                    <% } %>
                                </td>
                            </tr>
                        <% } %>
                        </tbody>
                    </table>
                </div>
            </section>

            <section class="panel panel-spaced">
                <h3>Dynamic Fraud Rule Configuration</h3>
                <p class="hint">Adjust weight (0–1), threshold/ceiling/start-hour, velocity window/end-hour, and active state.</p>
                <div class="table-scroll">
                    <table>
                        <thead>
                        <tr><th>Rule Name</th><th>Weight / Threshold / Window / State</th></tr>
                        </thead>
                        <tbody>
                        <% if (rules != null) {
                            for (FraudRule r : rules) {
                                RuleConfig cfg = ruleConfigs != null ? ruleConfigs.get(r.getName()) : null;
                                double weight = cfg != null ? cfg.getWeight() : r.getWeight();
                                boolean enabled = cfg == null || cfg.isEnabled();
                                String thresholdVal = (cfg != null && cfg.getThresholdValue() != null)
                                        ? String.format("%.0f", cfg.getThresholdValue()) : "";
                                String windowVal = (cfg != null && cfg.getWindowMinutes() != null)
                                        ? String.valueOf(cfg.getWindowMinutes()) : "";
                        %>
                            <tr>
                                <td><strong><%= HtmlUtil.escape(r.getName()) %></strong></td>
                                <td>
                                    <form method="post" action="<%= request.getContextPath() %>/admin/users" class="inline-rule-form">
                                        <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                                        <input type="hidden" name="action" value="updateRule">
                                        <input type="hidden" name="ruleName" value="<%= HtmlUtil.escape(r.getName()) %>">
                                        <input type="number" name="weight" step="0.05" min="0" max="1" value="<%= String.format("%.2f", weight) %>" class="rule-weight-input" title="Weight" required>
                                        <input type="number" name="thresholdValue" step="1" value="<%= HtmlUtil.escape(thresholdVal) %>" class="rule-threshold-input" placeholder="Threshold" title="Threshold / Ceiling / Start Hour">
                                        <input type="number" name="windowMinutes" step="1" value="<%= HtmlUtil.escape(windowVal) %>" class="rule-window-input" placeholder="Window" title="Window Minutes / End Hour">
                                        <label class="checkbox-inline">
                                            <input type="checkbox" name="enabled" value="true" <%= enabled ? "checked" : "" %>> Active
                                        </label>
                                        <button type="submit" class="btn-inline">Save</button>
                                    </form>
                                </td>
                            </tr>
                        <%  }
                        } %>
                        </tbody>
                    </table>
                </div>
            </section>
        </div>

        <section class="panel">
            <h3>Create User</h3>
            <form method="post" action="<%= request.getContextPath() %>/admin/users">
                <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                <input type="hidden" name="action" value="create">

                <label for="username">Username</label>
                <input type="text" id="username" name="username" required>

                <label for="fullName">Full Name</label>
                <input type="text" id="fullName" name="fullName" required>

                <label for="role">Role</label>
                <select id="role" name="role" required>
                    <option value="ANALYST">ANALYST</option>
                    <option value="ADMIN">ADMIN</option>
                </select>

                <label for="password">Initial Password (min 8 characters)</label>
                <input type="password" id="password" name="password" minlength="8" required>

                <button type="submit">Create Account</button>
            </form>
        </section>
    </div>

    <section class="panel panel-spaced">
        <h3>Security &amp; Compliance Audit Trail</h3>
        <div class="table-scroll">
            <table>
                <thead>
                <tr><th>Time</th><th>Actor</th><th>Action</th><th>Target</th><th>Details</th></tr>
                </thead>
                <tbody>
                <% if (auditLogs == null || auditLogs.isEmpty()) { %>
                    <tr><td colspan="5" class="empty-state">No audit events recorded yet.</td></tr>
                <% } else {
                    for (AuditLogEntry log : auditLogs) { %>
                    <tr>
                        <td><%= log.getCreatedAt() != null ? log.getCreatedAt().format(fmt) : "" %></td>
                        <td><strong><%= HtmlUtil.escape(log.getActor()) %></strong></td>
                        <td><span class="badge badge-neutral"><%= HtmlUtil.escape(log.getAction()) %></span></td>
                        <td><%= HtmlUtil.escape(log.getTarget()) %></td>
                        <td><%= HtmlUtil.escape(log.getDetails()) %></td>
                    </tr>
                <%  }
                } %>
                </tbody>
            </table>
        </div>
    </section>
</main>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
