<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Customer, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List, java.util.Map" %>
<%
    List<Customer> customers = (List<Customer>) request.getAttribute("customers");
    Map<Long, Integer> txnCounts = (Map<Long, Integer>) request.getAttribute("txnCounts");
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Customers</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Monitored Customers</h2>
    </div>

    <% if (request.getAttribute("error") != null) { %>
        <p class="error-text"><%= HtmlUtil.escape(request.getAttribute("error")) %></p>
    <% } %>

    <div class="panel-row">
        <section class="panel">
            <h3>Customer Directory (<%= customers.size() %>)</h3>
            <div class="table-scroll">
                <table>
                    <thead>
                    <tr><th>ID</th><th>Full Name</th><th>Home</th><th>Device</th><th>Tier</th><th>Txns</th></tr>
                    </thead>
                    <tbody>
                    <% if (customers.isEmpty()) { %>
                        <tr><td colspan="6" class="empty-state">No customers registered.</td></tr>
                    <% } else {
                        for (Customer c : customers) {
                            int count = txnCounts != null ? txnCounts.getOrDefault(c.getId(), 0) : 0;
                    %>
                        <tr>
                            <td>#<%= c.getId() %></td>
                            <td>
                                <a class="link-btn" href="<%= request.getContextPath() %>/customers/detail?id=<%= c.getId() %>"><%= HtmlUtil.escape(c.getFullName()) %></a><br>
                                <span class="hint"><%= HtmlUtil.escape(c.getEmail()) %></span>
                            </td>
                            <td><%= HtmlUtil.escape(c.getHomeLocation()) %></td>
                            <td><%= HtmlUtil.escape(c.getRegisteredDeviceId()) %></td>
                            <td><span class="badge badge-<%= c.getRiskTier().name().toLowerCase() %>"><%= HtmlUtil.escape(c.getRiskTier().name()) %></span></td>
                            <td><%= count %></td>
                        </tr>
                    <%  }
                    } %>
                    </tbody>
                </table>
            </div>
        </section>

        <section class="panel">
            <h3>Register Customer</h3>
            <form method="post" action="<%= request.getContextPath() %>/customers">
                <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">

                <label for="fullName">Full Name</label>
                <input type="text" id="fullName" name="fullName" required>

                <label for="email">Email</label>
                <input type="email" id="email" name="email">

                <label for="homeLocation">Home Location</label>
                <input type="text" id="homeLocation" name="homeLocation" required>

                <label for="registeredDeviceId">Registered Device ID</label>
                <input type="text" id="registeredDeviceId" name="registeredDeviceId" required>

                <label for="riskTier">Risk Tier</label>
                <select id="riskTier" name="riskTier">
                    <option value="STANDARD">STANDARD</option>
                    <option value="WATCHLIST">WATCHLIST</option>
                    <option value="BLOCKED">BLOCKED</option>
                </select>

                <button type="submit">Add Customer</button>
            </form>
        </section>
    </div>
</main>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
