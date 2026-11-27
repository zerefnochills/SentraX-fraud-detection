<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Transaction, com.synapsecalyx.sentrax.model.Customer, com.synapsecalyx.sentrax.model.Alert, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List, java.time.format.DateTimeFormatter" %>
<%
    DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    Transaction txn = (Transaction) request.getAttribute("transaction");
    Customer customer = (Customer) request.getAttribute("customer");
    List<Alert> alerts = (List<Alert>) request.getAttribute("alerts");
    boolean updated = Boolean.TRUE.equals(request.getAttribute("updated"));
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Case #<%= txn.getId() %></title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Case Investigation &middot; Transaction #<%= txn.getId() %></h2>
        <a class="link-btn" href="<%= request.getContextPath() %>/dashboard">&larr; Back to dashboard</a>
    </div>

    <% if (updated) { %>
        <p class="success-text">Case disposition saved and linked alerts resolved atomically.</p>
    <% } %>

    <div class="result-card result-<%= txn.getRiskLevel().name().toLowerCase() %>">
        <svg class="risk-gauge" viewBox="0 0 200 120" data-score="<%= String.format("%.1f", txn.getRiskScore()) %>" data-level="<%= txn.getRiskLevel().name().toLowerCase() %>">
            <path class="gauge-track" d="M 20 100 A 80 80 0 0 1 180 100"></path>
            <path class="gauge-arc gauge-arc-<%= txn.getRiskLevel().name().toLowerCase() %>" d="M 20 100 A 80 80 0 0 1 180 100" stroke-dasharray="251.3" stroke-dashoffset="251.3"></path>
            <text class="gauge-score-text" x="100" y="88"><%= String.format("%.0f", txn.getRiskScore()) %></text>
            <text class="gauge-caption-text" x="100" y="106">/ 100 RISK</text>
        </svg>
        <p class="result-label"><%= HtmlUtil.escape(txn.getRiskLevel().getLabel()) %></p>
    </div>

    <div class="kv-grid">
        <div class="kv-item">
            <span class="kv-label">Risk Assessment</span>
            <span class="kv-value">
                <span class="badge badge-<%= txn.getRiskLevel().name().toLowerCase() %>">
                    <%= HtmlUtil.escape(txn.getRiskLevel().getLabel()) %> (<%= String.format("%.1f", txn.getRiskScore()) %>)
                </span>
            </span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Status</span>
            <span class="kv-value"><span class="badge badge-<%= txn.getStatus().name().toLowerCase() %>"><%= HtmlUtil.escape(txn.getStatus().name()) %></span></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Amount</span>
            <span class="kv-value"><%= String.format("%.2f", txn.getAmount()) %> <%= HtmlUtil.escape(txn.getCurrency()) %></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Merchant &middot; Location</span>
            <span class="kv-value"><%= HtmlUtil.escape(txn.getMerchant()) %> &middot; <%= HtmlUtil.escape(txn.getLocation()) %></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Device ID</span>
            <span class="kv-value"><%= HtmlUtil.escape(txn.getDeviceId()) %></span>
        </div>
        <div class="kv-item">
            <span class="kv-label">Customer</span>
            <span class="kv-value">
                <% if (customer != null) { %>
                    <a href="<%= request.getContextPath() %>/customers/detail?id=<%= customer.getId() %>"><%= HtmlUtil.escape(customer.getFullName()) %></a>
                    (Home: <%= HtmlUtil.escape(customer.getHomeLocation()) %>)
                <% } else { %>
                    Customer #<%= txn.getCustomerId() %>
                <% } %>
            </span>
        </div>
    </div>

    <% if (txn.getReviewedBy() != null) { %>
    <section class="panel">
        <h3>Audit Disposition</h3>
        <p>Reviewed by <strong><%= HtmlUtil.escape(txn.getReviewedBy()) %></strong>
            <%= txn.getReviewedAt() != null ? ("on " + txn.getReviewedAt().format(fmt)) : "" %></p>
        <% if (txn.getResolutionNote() != null && !txn.getResolutionNote().isBlank()) { %>
            <p class="hint">Note: <%= HtmlUtil.escape(txn.getResolutionNote()) %></p>
        <% } %>
    </section>
    <% } %>

    <div class="panel-grid-2 panel-spaced">
        <section class="panel">
            <h3>Linked Alerts (<%= alerts.size() %>)</h3>
            <% if (alerts.isEmpty()) { %>
                <p class="empty-state">No alerts were triggered for this transaction.</p>
            <% } else { %>
                <ul class="alert-list">
                <% for (Alert a : alerts) { %>
                    <li>
                        <strong><%= HtmlUtil.escape(a.getRuleName()) %></strong>
                        <span class="badge <%= a.isResolved() ? "badge-cleared" : "badge-flagged" %>">
                            <%= a.isResolved() ? "Resolved" : "Open" %>
                        </span><br>
                        <span><%= HtmlUtil.escape(a.getMessage()) %></span>
                    </li>
                <% } %>
                </ul>
            <% } %>
        </section>

        <section class="panel">
            <h3>Analyst Case Disposition</h3>
            <p class="hint">Updating the disposition closes all open alerts for this transaction inside one database transaction.</p>
            <form method="post" action="<%= request.getContextPath() %>/transactions/detail">
                <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                <input type="hidden" name="transactionId" value="<%= txn.getId() %>">

                <label for="resolutionNote">Investigation Note</label>
                <textarea id="resolutionNote" name="resolutionNote" rows="3" maxlength="255" placeholder="Customer verified via phone / card blocked..."><%= HtmlUtil.escape(txn.getResolutionNote()) %></textarea>

                <div class="action-row">
                    <button type="submit" name="disposition" value="CLEARED" class="btn-inline btn-safe">Clear as Legitimate</button>
                    <button type="submit" name="disposition" value="CONFIRMED_FRAUD" class="btn-inline btn-danger">Confirm Fraud</button>
                </div>
            </form>
        </section>
    </div>
</main>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
