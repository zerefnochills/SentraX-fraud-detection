<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Customer, com.synapsecalyx.sentrax.model.Transaction, com.synapsecalyx.sentrax.dao.TransactionDAO, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List, java.time.format.DateTimeFormatter" %>
<%
    DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    Customer customer = (Customer) request.getAttribute("customer");
    List<Transaction> history = (List<Transaction>) request.getAttribute("history");
    TransactionDAO.CustomerBaseline baseline = (TransactionDAO.CustomerBaseline) request.getAttribute("baseline");
    double averageSpend = (Double) request.getAttribute("averageSpend");
    boolean updated = Boolean.TRUE.equals(request.getAttribute("updated"));
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | <%= HtmlUtil.escape(customer.getFullName()) %></title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Customer Profile &middot; <%= HtmlUtil.escape(customer.getFullName()) %></h2>
        <a class="link-btn" href="<%= request.getContextPath() %>/customers">&larr; All customers</a>
    </div>

    <% if (updated) { %>
        <p class="success-text">Customer risk tier updated.</p>
    <% } %>

    <div class="kv-grid">
        <div class="kv-item">
            <span class="kv-label">Email</span>
            <span class="kv-value"><%= HtmlUtil.escape(customer.getEmail()) %></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Home Location</span>
            <span class="kv-value"><%= HtmlUtil.escape(customer.getHomeLocation()) %></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Registered Device</span>
            <span class="kv-value"><%= HtmlUtil.escape(customer.getRegisteredDeviceId()) %></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Risk Tier</span>
            <span class="kv-value"><span class="badge badge-<%= customer.getRiskTier().name().toLowerCase() %>"><%= HtmlUtil.escape(customer.getRiskTier().name()) %></span></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Average Spend (<%= baseline != null ? baseline.getTxCount() : history.size() %> txns)</span>
            <span class="kv-value"><%= String.format("%.2f", averageSpend) %> INR</span>
        </div>
        <% if (baseline != null) { %>
        <div class="kv-item">
            <span class="kv-label">Max Single Spend</span>
            <span class="kv-value"><%= String.format("%.2f", baseline.getMaxSpend()) %> INR</span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Footprint Diversity</span>
            <span class="kv-value"><%= baseline.getDistinctLocations() %> locations &middot; <%= baseline.getDistinctDevices() %> devices</span>
        </div>
        <% } %>
    </div>

    <section class="panel">
        <h3>Watchlist &amp; Account Controls</h3>
        <form method="post" action="<%= request.getContextPath() %>/customers/detail" class="inline-rule-form">
            <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
            <input type="hidden" name="customerId" value="<%= customer.getId() %>">
            <select name="riskTier">
                <option value="STANDARD" <%= customer.getRiskTier() == Customer.RiskTier.STANDARD ? "selected" : "" %>>STANDARD (Normal scoring)</option>
                <option value="WATCHLIST" <%= customer.getRiskTier() == Customer.RiskTier.WATCHLIST ? "selected" : "" %>>WATCHLIST (+15 risk uplift)</option>
                <option value="BLOCKED" <%= customer.getRiskTier() == Customer.RiskTier.BLOCKED ? "selected" : "" %>>BLOCKED (Auto-flag all activity)</option>
            </select>
            <button type="submit" class="btn-inline">Update Risk Tier</button>
        </form>
    </section>

    <section class="panel panel-spaced">
        <h3>Transaction History</h3>
        <div class="table-scroll">
            <table>
                <thead>
                <tr><th>ID</th><th>Amount</th><th>Merchant</th><th>Location</th><th>Device</th><th>Risk</th><th>Status</th><th>Time</th></tr>
                </thead>
                <tbody>
                <% if (history.isEmpty()) { %>
                    <tr><td colspan="8" class="empty-state">No transactions recorded for this customer.</td></tr>
                <% } else {
                    for (Transaction t : history) { %>
                    <tr class="row-<%= t.getRiskLevel().name().toLowerCase() %>">
                        <td><a class="link-btn" href="<%= request.getContextPath() %>/transactions/detail?id=<%= t.getId() %>">#<%= t.getId() %></a></td>
                        <td><%= String.format("%.2f", t.getAmount()) %> <%= HtmlUtil.escape(t.getCurrency()) %></td>
                        <td><%= HtmlUtil.escape(t.getMerchant()) %></td>
                        <td><%= HtmlUtil.escape(t.getLocation()) %></td>
                        <td><%= HtmlUtil.escape(t.getDeviceId()) %></td>
                        <td><span class="badge badge-<%= t.getRiskLevel().name().toLowerCase() %>"><%= HtmlUtil.escape(t.getRiskLevel().getLabel()) %> (<%= String.format("%.0f", t.getRiskScore()) %>)</span></td>
                        <td><span class="badge badge-<%= t.getStatus().name().toLowerCase() %>"><%= HtmlUtil.escape(t.getStatus().name()) %></span></td>
                        <td><%= t.getTimestamp() != null ? t.getTimestamp().format(fmt) : "" %></td>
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
