<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil" %>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Change Password</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container narrow">
    <h2>Change Password</h2>

    <% if (request.getAttribute("error") != null) { %>
        <p class="error-text"><%= HtmlUtil.escape(request.getAttribute("error")) %></p>
    <% } %>
    <% if (request.getAttribute("success") != null) { %>
        <p class="success-text"><%= HtmlUtil.escape(request.getAttribute("success")) %></p>
    <% } %>

    <form method="post" action="<%= request.getContextPath() %>/account/password" class="form-card">
        <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">

        <label for="currentPassword">Current Password</label>
        <input type="password" id="currentPassword" name="currentPassword" required>

        <label for="newPassword">New Password (min 8 characters)</label>
        <input type="password" id="newPassword" name="newPassword" minlength="8" required>

        <label for="confirmPassword">Confirm New Password</label>
        <input type="password" id="confirmPassword" name="confirmPassword" minlength="8" required>

        <button type="submit">Update Password</button>
    </form>
</main>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
