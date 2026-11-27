<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Transaction, com.synapsecalyx.sentrax.model.Alert, com.synapsecalyx.sentrax.model.Customer, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List, java.util.Map, java.time.format.DateTimeFormatter" %>
<%
    DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    Map<Long, Customer> customerMap = (Map<Long, Customer>) request.getAttribute("customerMap");
    String filterRisk = (String) request.getAttribute("filterRiskLevel");
    String filterStatus = (String) request.getAttribute("filterStatus");
    String filterQuery = (String) request.getAttribute("filterQuery");
    int currentPage = (Integer) request.getAttribute("currentPage");
    int totalPages = (Integer) request.getAttribute("totalPages");
    int totalFiltered = (Integer) request.getAttribute("totalFiltered");
    Map<String, Integer> ruleAlertCounts = (Map<String, Integer>) request.getAttribute("ruleAlertCounts");
    int maxRuleCount = 1;
    if (ruleAlertCounts != null) {
        for (Integer cnt : ruleAlertCounts.values()) {
            if (cnt != null && cnt > maxRuleCount) {
                maxRuleCount = cnt;
            }
        }
    }
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Command Center</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Fraud Operations Command Center</h2>
        <div class="action-row">
            <button type="button" id="liveRefreshBtn" class="btn-inline btn-secondary" data-metrics-url="<%= request.getContextPath() %>/api/metrics">Live Refresh: Off</button>
            <a class="btn btn-inline" href="<%= request.getContextPath() %>/transaction/new">+ Evaluate Transaction</a>
            <a class="btn btn-inline btn-secondary" href="<%= request.getContextPath() %>/transactions/import">Batch Import</a>
            <a class="btn btn-inline btn-secondary" href="<%= request.getContextPath() %>/transactions/export?riskLevel=<%= HtmlUtil.encodeUrlParam(filterRisk) %>&status=<%= HtmlUtil.encodeUrlParam(filterStatus) %>&q=<%= HtmlUtil.encodeUrlParam(filterQuery) %>">Export CSV</a>
        </div>
    </div>

    <div class="shortcut-bar">
        Shortcuts: <span class="kbd-pill">/</span> Search &middot;
        <span class="kbd-pill">N</span> New Transaction &middot;
        <span class="kbd-pill">A</span> Alerts &middot;
        <span class="kbd-pill">T</span> Toggle Theme &middot;
        <span class="kbd-pill">Esc</span> Close Inspector
    </div>

    <div class="stat-row">
        <div class="stat-card safe"><span id="kpiSafe" class="stat-value"><%= request.getAttribute("safeCount") %></span><span>Safe</span></div>
        <div class="stat-card suspicious"><span id="kpiSuspicious" class="stat-value"><%= request.getAttribute("suspiciousCount") %></span><span>Suspicious</span></div>
        <div class="stat-card fraud"><span id="kpiFraud" class="stat-value"><%= request.getAttribute("fraudCount") %></span><span>Fraud</span></div>
        <div class="stat-card alerts"><span id="kpiOpenAlerts" class="stat-value"><%= ((List<?>) request.getAttribute("unresolvedAlerts")).size() %></span><span>Open Alerts</span></div>
    </div>

    <form method="get" action="<%= request.getContextPath() %>/dashboard" class="filter-bar">
        <input id="dashboardSearchInput" type="text" name="q" placeholder="Search customer, merchant, location, device..." value="<%= HtmlUtil.escape(filterQuery) %>">
        <select name="riskLevel">
            <option value="">All Risk Levels</option>
            <option value="SAFE" <%= "SAFE".equals(filterRisk) ? "selected" : "" %>>Safe</option>
            <option value="SUSPICIOUS" <%= "SUSPICIOUS".equals(filterRisk) ? "selected" : "" %>>Suspicious</option>
            <option value="FRAUD" <%= "FRAUD".equals(filterRisk) ? "selected" : "" %>>Fraud</option>
        </select>
        <select name="status">
            <option value="">All Statuses</option>
            <option value="APPROVED" <%= "APPROVED".equals(filterStatus) ? "selected" : "" %>>Approved</option>
            <option value="FLAGGED" <%= "FLAGGED".equals(filterStatus) ? "selected" : "" %>>Flagged</option>
            <option value="CLEARED" <%= "CLEARED".equals(filterStatus) ? "selected" : "" %>>Cleared</option>
            <option value="CONFIRMED_FRAUD" <%= "CONFIRMED_FRAUD".equals(filterStatus) ? "selected" : "" %>>Confirmed Fraud</option>
        </select>
        <button type="submit" class="btn-inline">Apply</button>
        <a class="link-btn" href="<%= request.getContextPath() %>/dashboard">Reset</a>
    </form>

    <div class="panel-row">
        <div>
            <section class="panel">
                <h3>7-Day Transaction Volume by Risk</h3>
                <svg id="trendChartSvg" class="trend-svg" viewBox="0 0 420 120" data-metrics-url="<%= request.getContextPath() %>/api/metrics"></svg>
            </section>

            <section class="panel panel-spaced">
                <h3>Transactions (<%= totalFiltered %>)</h3>
                <div class="table-scroll">
                    <table>
                        <thead>
                        <tr><th>ID</th><th>Customer</th><th>Amount</th><th>Merchant / Location</th><th>Risk</th><th>Status</th><th>Time</th><th></th></tr>
                        </thead>
                        <tbody>
                        <%
                            List<Transaction> txns = (List<Transaction>) request.getAttribute("recentTransactions");
                            if (txns.isEmpty()) {
                        %>
                            <tr><td colspan="8" class="empty-state">No transactions match the selected filters.</td></tr>
                        <%
                            } else {
                                for (Transaction t : txns) {
                                    Customer c = customerMap != null ? customerMap.get(t.getCustomerId()) : null;
                                    String customerLabel = c != null ? c.getFullName() : ("Customer #" + t.getCustomerId());
                        %>
                        <tr class="row-<%= t.getRiskLevel().name().toLowerCase() %>">
                            <td><a class="link-btn" href="<%= request.getContextPath() %>/transactions/detail?id=<%= t.getId() %>">#<%= t.getId() %></a></td>
                            <td><a href="<%= request.getContextPath() %>/customers/detail?id=<%= t.getCustomerId() %>"><%= HtmlUtil.escape(customerLabel) %></a></td>
                            <td><%= String.format("%.2f", t.getAmount()) %> <%= HtmlUtil.escape(t.getCurrency()) %></td>
                            <td><%= HtmlUtil.escape(t.getMerchant()) %> &middot; <%= HtmlUtil.escape(t.getLocation()) %></td>
                            <td><span class="badge badge-<%= t.getRiskLevel().name().toLowerCase() %>"><%= HtmlUtil.escape(t.getRiskLevel().getLabel()) %> (<%= String.format("%.0f", t.getRiskScore()) %>)</span></td>
                            <td><span id="txnStatusBadge-<%= t.getId() %>" class="badge badge-<%= t.getStatus().name().toLowerCase() %>"><%= HtmlUtil.escape(t.getStatus().name()) %></span></td>
                            <td><%= t.getTimestamp() != null ? t.getTimestamp().format(fmt) : "" %></td>
                            <td><button type="button" class="btn-inline btn-secondary quick-inspect-btn" data-txn-id="<%= t.getId() %>">Quick View</button></td>
                        </tr>
                        <%      }
                            }
                        %>
                        </tbody>
                    </table>
                </div>
                <div class="pagination">
                    <span>Page <%= currentPage %> of <%= totalPages %></span>
                    <div>
                        <% if (currentPage > 1) { %>
                            <a class="link-btn" href="<%= request.getContextPath() %>/dashboard?page=<%= currentPage - 1 %>&riskLevel=<%= HtmlUtil.encodeUrlParam(filterRisk) %>&status=<%= HtmlUtil.encodeUrlParam(filterStatus) %>&q=<%= HtmlUtil.encodeUrlParam(filterQuery) %>">&larr; Prev</a>
                        <% } %>
                        <% if (currentPage < totalPages) { %>
                            <a class="link-btn" href="<%= request.getContextPath() %>/dashboard?page=<%= currentPage + 1 %>&riskLevel=<%= HtmlUtil.encodeUrlParam(filterRisk) %>&status=<%= HtmlUtil.encodeUrlParam(filterStatus) %>&q=<%= HtmlUtil.encodeUrlParam(filterQuery) %>">Next &rarr;</a>
                        <% } %>
                    </div>
                </div>
            </section>
        </div>

        <div>
            <section class="panel">
                <h3>Flagged Queue</h3>
                <ul class="alert-list">
                    <%
                        List<Transaction> flagged = (List<Transaction>) request.getAttribute("flaggedTransactions");
                        if (flagged.isEmpty()) {
                    %>
                        <li class="empty-state">No flagged transactions awaiting review.</li>
                    <%  } else {
                            for (Transaction f : flagged) {
                                Customer fc = customerMap != null ? customerMap.get(f.getCustomerId()) : null;
                    %>
                        <li>
                            <a class="link-btn" href="<%= request.getContextPath() %>/transactions/detail?id=<%= f.getId() %>">Txn #<%= f.getId() %></a>
                            &middot; <strong><%= String.format("%.2f", f.getAmount()) %> <%= HtmlUtil.escape(f.getCurrency()) %></strong><br>
                            <span><%= HtmlUtil.escape(fc != null ? fc.getFullName() : ("Customer #" + f.getCustomerId())) %> &middot; Score <%= String.format("%.0f", f.getRiskScore()) %></span>
                        </li>
                    <%      }
                        }
                    %>
                </ul>
            </section>

            <section class="panel panel-spaced">
                <h3>Open Alerts</h3>
                <ul class="alert-list">
                    <%
                        List<Alert> alerts = (List<Alert>) request.getAttribute("unresolvedAlerts");
                        if (alerts.isEmpty()) {
                    %>
                        <li class="empty-state">All alerts resolved.</li>
                    <%  } else {
                            int shown = 0;
                            for (Alert a : alerts) {
                                if (shown++ >= 6) break;
                    %>
                        <li>
                            <strong><%= HtmlUtil.escape(a.getRuleName()) %></strong> &middot;
                            <a href="<%= request.getContextPath() %>/transactions/detail?id=<%= a.getTransactionId() %>">txn #<%= a.getTransactionId() %></a><br>
                            <span><%= HtmlUtil.escape(a.getMessage()) %></span>
                        </li>
                    <%      }
                        }
                    %>
                </ul>
                <a class="link-btn" href="<%= request.getContextPath() %>/alerts">Manage all alerts &rarr;</a>
            </section>

            <section class="panel panel-spaced">
                <h3>Rule Trigger Analytics</h3>
                <% if (ruleAlertCounts == null || ruleAlertCounts.isEmpty()) { %>
                    <p class="empty-state">No rule triggers recorded yet.</p>
                <% } else { %>
                    <ul class="alert-list">
                    <% for (Map.Entry<String, Integer> entry : ruleAlertCounts.entrySet()) { %>
                        <li>
                            <div class="rule-stat-row">
                                <strong><%= HtmlUtil.escape(entry.getKey()) %></strong>
                                <span><%= entry.getValue() %> alerts</span>
                            </div>
                            <progress class="risk-progress" value="<%= entry.getValue() %>" max="<%= maxRuleCount %>"></progress>
                        </li>
                    <% } %>
                    </ul>
                <% } %>
            </section>
        </div>
    </div>
</main>

<div id="caseDrawerBackdrop" class="drawer-backdrop"></div>
<aside id="caseDrawer" class="drawer" aria-label="Quick Case Inspector">
    <div class="drawer-header">
        <h3 id="caseDrawerTitle">Case Inspector</h3>
        <button type="button" id="closeDrawerBtn" class="btn-inline btn-secondary">Close</button>
    </div>
    <div id="caseDrawerBody"></div>
</aside>

<div id="toastContainer" class="toast-container" aria-live="polite"></div>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
