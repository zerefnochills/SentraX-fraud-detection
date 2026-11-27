<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Alert, com.synapsecalyx.sentrax.model.Transaction, com.synapsecalyx.sentrax.model.Customer, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List, java.util.Map, java.time.format.DateTimeFormatter" %>
<%
    DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    String tab = (String) request.getAttribute("tab");
    int openCount = (Integer) request.getAttribute("openAlertCount");
    int resolvedCount = (Integer) request.getAttribute("resolvedAlertCount");
    Map<Long, Transaction> txnMap = (Map<Long, Transaction>) request.getAttribute("transactionMap");
    Map<Long, Customer> customerMap = (Map<Long, Customer>) request.getAttribute("customerMap");
    List<Alert> alerts = (List<Alert>) request.getAttribute("alerts");
    boolean openTab = !"resolved".equals(tab);
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Alerts</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Fraud Alerts Console</h2>
    </div>

    <div class="tabs">
        <a class="tab-link <%= openTab ? "active" : "" %>" href="<%= request.getContextPath() %>/alerts?tab=open">
            Open Alerts (<%= openCount %>)
        </a>
        <a class="tab-link <%= !openTab ? "active" : "" %>" href="<%= request.getContextPath() %>/alerts?tab=resolved">
            Resolved History (<%= resolvedCount %>)
        </a>
    </div>

    <section class="panel">
        <% if (openTab && alerts != null && !alerts.isEmpty()) { %>
            <form id="bulkAlertForm" method="post" action="<%= request.getContextPath() %>/alerts" class="bulk-toolbar">
                <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                <input type="hidden" name="bulk" value="1">
                <label class="checkbox-inline">
                    <input type="checkbox" id="selectAllAlerts"> Select All
                </label>
                <button type="submit" class="btn-inline btn-safe">Resolve Selected</button>
            </form>
        <% } %>

        <div class="table-scroll">
            <table>
                <thead>
                <tr>
                    <% if (openTab) { %><th></th><% } %>
                    <th>Transaction</th>
                    <th>Customer / Amount</th>
                    <th>Rule</th>
                    <th>Message</th>
                    <th>Raised</th>
                    <th><%= openTab ? "Action" : "Resolution" %></th>
                </tr>
                </thead>
                <tbody>
                <% if (alerts == null || alerts.isEmpty()) { %>
                    <tr><td colspan="<%= openTab ? 7 : 6 %>" class="empty-state">No alerts in this view.</td></tr>
                <% } else {
                    for (Alert a : alerts) {
                        Transaction txn = txnMap != null ? txnMap.get(a.getTransactionId()) : null;
                        Customer cust = (txn != null && customerMap != null) ? customerMap.get(txn.getCustomerId()) : null;
                %>
                    <tr>
                        <% if (openTab) { %>
                            <td>
                                <input type="checkbox" class="alert-checkbox" form="bulkAlertForm" name="alertIds" value="<%= a.getId() %>">
                            </td>
                        <% } %>
                        <td><a class="link-btn" href="<%= request.getContextPath() %>/transactions/detail?id=<%= a.getTransactionId() %>">#<%= a.getTransactionId() %></a></td>
                        <td>
                            <% if (txn != null) { %>
                                <strong><%= HtmlUtil.escape(cust != null ? cust.getFullName() : ("Customer #" + txn.getCustomerId())) %></strong><br>
                                <span class="hint"><%= String.format("%.2f", txn.getAmount()) %> <%= HtmlUtil.escape(txn.getCurrency()) %></span>
                            <% } else { %>
                                &mdash;
                            <% } %>
                        </td>
                        <td><strong><%= HtmlUtil.escape(a.getRuleName()) %></strong></td>
                        <td><%= HtmlUtil.escape(a.getMessage()) %></td>
                        <td><%= a.getCreatedAt() != null ? a.getCreatedAt().format(fmt) : "" %></td>
                        <td>
                            <% if (!a.isResolved()) { %>
                                <form method="post" action="<%= request.getContextPath() %>/alerts">
                                    <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                                    <input type="hidden" name="alertId" value="<%= a.getId() %>">
                                    <button type="submit" class="btn-inline">Resolve</button>
                                </form>
                            <% } else { %>
                                <span class="badge badge-cleared">Resolved</span><br>
                                <span class="hint">by <%= HtmlUtil.escape(a.getResolvedBy()) %><%= a.getResolvedAt() != null ? (" at " + a.getResolvedAt().format(fmt)) : "" %></span>
                            <% } %>
                        </td>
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
