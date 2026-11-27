<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Customer, com.synapsecalyx.sentrax.model.Transaction, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List" %>
<%
    List<Customer> customers = (List<Customer>) request.getAttribute("customers");
    String csvPayload = (String) request.getAttribute("csvPayload");
    List<Transaction> processedRows = (List<Transaction>) request.getAttribute("processedRows");
    List<String> rowErrors = (List<String>) request.getAttribute("rowErrors");
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Batch Import</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Batch Transaction CSV Import</h2>
        <button type="button" id="loadSampleBatchBtn" class="btn-inline btn-secondary">Load Sample Batch</button>
    </div>

    <% if (request.getAttribute("error") != null) { %>
        <p class="error-text"><%= HtmlUtil.escape(request.getAttribute("error")) %></p>
    <% } %>

    <section class="panel">
        <p class="hint">Format: <code>customerId,amount,currency,merchant,location,deviceId</code> (one transaction per line, optional header row, max 200 lines).</p>
        <form method="post" action="<%= request.getContextPath() %>/transactions/import">
            <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
            <label for="csvPayload">CSV Rows</label>
            <textarea id="csvPayload" name="csvPayload" rows="7" placeholder="1,480.00,INR,Big Bazaar,Noida,DEV-1001" required><%= HtmlUtil.escape(csvPayload) %></textarea>
            <button type="submit" class="btn-inline">Run Batch Scoring</button>
        </form>
    </section>

    <% if (processedRows != null) { %>
    <div class="stat-row panel-spaced">
        <div class="stat-card safe"><span class="stat-value"><%= request.getAttribute("safeCount") %></span><span>Safe</span></div>
        <div class="stat-card suspicious"><span class="stat-value"><%= request.getAttribute("suspiciousCount") %></span><span>Suspicious</span></div>
        <div class="stat-card fraud"><span class="stat-value"><%= request.getAttribute("fraudCount") %></span><span>Fraud</span></div>
        <div class="stat-card alerts"><span class="stat-value"><%= rowErrors != null ? rowErrors.size() : 0 %></span><span>Row Errors</span></div>
    </div>

    <% if (rowErrors != null && !rowErrors.isEmpty()) { %>
    <section class="panel panel-spaced">
        <h3>Skipped / Invalid Rows</h3>
        <ul class="alert-list">
            <% for (String err : rowErrors) { %>
                <li class="error-text"><%= HtmlUtil.escape(err) %></li>
            <% } %>
        </ul>
    </section>
    <% } %>

    <section class="panel panel-spaced">
        <h3>Scored Batch Results (<%= processedRows.size() %>)</h3>
        <div class="table-scroll">
            <table>
                <thead>
                <tr><th>ID</th><th>Customer</th><th>Amount</th><th>Merchant / Location</th><th>Risk</th><th>Status</th></tr>
                </thead>
                <tbody>
                <% for (Transaction t : processedRows) { %>
                    <tr class="row-<%= t.getRiskLevel().name().toLowerCase() %>">
                        <td><a class="link-btn" href="<%= request.getContextPath() %>/transactions/detail?id=<%= t.getId() %>">#<%= t.getId() %></a></td>
                        <td>#<%= t.getCustomerId() %></td>
                        <td><%= String.format("%.2f", t.getAmount()) %> <%= HtmlUtil.escape(t.getCurrency()) %></td>
                        <td><%= HtmlUtil.escape(t.getMerchant()) %> &middot; <%= HtmlUtil.escape(t.getLocation()) %></td>
                        <td><span class="badge badge-<%= t.getRiskLevel().name().toLowerCase() %>"><%= HtmlUtil.escape(t.getRiskLevel().getLabel()) %> (<%= String.format("%.0f", t.getRiskScore()) %>)</span></td>
                        <td><span class="badge badge-<%= t.getStatus().name().toLowerCase() %>"><%= HtmlUtil.escape(t.getStatus().name()) %></span></td>
                    </tr>
                <% } %>
                </tbody>
            </table>
        </div>
    </section>
    <% } %>
</main>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
