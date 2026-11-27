<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Customer, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List" %>
<%
    String formCustomerId = (String) request.getAttribute("formCustomerId");
    String formAmount = (String) request.getAttribute("formAmount");
    String formCurrency = (String) request.getAttribute("formCurrency");
    String formMerchant = (String) request.getAttribute("formMerchant");
    String formLocation = (String) request.getAttribute("formLocation");
    String formDeviceId = (String) request.getAttribute("formDeviceId");
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | New Transaction</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container narrow">
    <div class="page-header">
        <h2>Evaluate Transaction</h2>
        <div class="action-row">
            <button type="button" id="fillNormalBtn" class="btn-inline btn-secondary">Fill Baseline</button>
            <button type="button" id="fillAnomalyBtn" class="btn-inline btn-secondary">Simulate Anomaly</button>
        </div>
    </div>

    <% if (request.getAttribute("error") != null) { %>
        <p class="error-text"><%= HtmlUtil.escape(request.getAttribute("error")) %></p>
    <% } %>

    <form method="post" action="<%= request.getContextPath() %>/transaction/new" class="form-card">
        <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">

        <label for="customerId">Customer</label>
        <select id="customerId" name="customerId" required>
            <%
                List<Customer> customers = (List<Customer>) request.getAttribute("customers");
                for (Customer c : customers) {
                    boolean selected = formCustomerId != null && formCustomerId.equals(String.valueOf(c.getId()));
            %>
            <option value="<%= c.getId() %>"
                    data-location="<%= HtmlUtil.escape(c.getHomeLocation()) %>"
                    data-device="<%= HtmlUtil.escape(c.getRegisteredDeviceId()) %>"
                    <%= selected ? "selected" : "" %>>
                <%= HtmlUtil.escape(c.getFullName()) %> (#<%= c.getId() %>)
            </option>
            <% } %>
        </select>
        <p id="customerBaselineHint" class="hint"></p>

        <label for="amount">Amount</label>
        <input type="number" step="0.01" id="amount" name="amount" value="<%= HtmlUtil.escape(formAmount) %>" required>

        <label for="currency">Currency</label>
        <input type="text" id="currency" name="currency" value="<%= formCurrency != null ? HtmlUtil.escape(formCurrency) : "INR" %>" required>

        <label for="merchant">Merchant</label>
        <input type="text" id="merchant" name="merchant" value="<%= HtmlUtil.escape(formMerchant) %>" required>

        <label for="location">Location</label>
        <input type="text" id="location" name="location" value="<%= HtmlUtil.escape(formLocation) %>" required>

        <label for="deviceId">Device ID</label>
        <input type="text" id="deviceId" name="deviceId" value="<%= HtmlUtil.escape(formDeviceId) %>" required>

        <button type="submit">Evaluate Transaction</button>
    </form>
</main>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
