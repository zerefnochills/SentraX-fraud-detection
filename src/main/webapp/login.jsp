<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil" %>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Login</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body class="centered">
<div class="auth-card">
    <h1>SentraX</h1>
    <p class="subtitle">Real-Time Transaction Fraud Operations</p>

    <% if (request.getAttribute("error") != null) { %>
        <p class="error-text"><%= HtmlUtil.escape(request.getAttribute("error")) %></p>
    <% } %>

    <form method="post" action="<%= request.getContextPath() %>/login">
        <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
        <label for="username">Username</label>
        <input type="text" id="username" name="username" required autofocus>

        <label for="password">Password</label>
        <input type="password" id="password" name="password" required>

        <button type="submit">Log in</button>
    </form>
    <p class="hint">Demo analyst: <strong>analyst</strong> / <strong>analyst123</strong><br>
        Demo admin: <strong>admin</strong> / <strong>admin123</strong></p>
</div>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
