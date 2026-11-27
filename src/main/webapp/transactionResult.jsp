<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.Transaction, com.synapsecalyx.sentrax.engine.RiskScoringEngine, com.synapsecalyx.sentrax.util.HtmlUtil" %>
<%
    Transaction t = (Transaction) request.getAttribute("scoredTransaction");
    RiskScoringEngine.ScoringResult scoringResult =
            (RiskScoringEngine.ScoringResult) request.getAttribute("scoringResult");
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Evaluation Result</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container narrow">
    <h2>Evaluation Result</h2>
    <div class="result-card result-<%= t.getRiskLevel().name().toLowerCase() %>">
        <svg class="risk-gauge" viewBox="0 0 200 120" data-score="<%= String.format("%.1f", t.getRiskScore()) %>" data-level="<%= t.getRiskLevel().name().toLowerCase() %>">
            <path class="gauge-track" d="M 20 100 A 80 80 0 0 1 180 100"></path>
            <path class="gauge-arc gauge-arc-<%= t.getRiskLevel().name().toLowerCase() %>" d="M 20 100 A 80 80 0 0 1 180 100" stroke-dasharray="251.3" stroke-dashoffset="251.3"></path>
            <text class="gauge-score-text" x="100" y="88"><%= String.format("%.0f", t.getRiskScore()) %></text>
            <text class="gauge-caption-text" x="100" y="106">/ 100 RISK</text>
        </svg>
        <p class="result-label"><%= HtmlUtil.escape(t.getRiskLevel().getLabel()) %></p>
        <p>Transaction #<%= t.getId() %> &middot; <%= String.format("%.2f", t.getAmount()) %> <%= HtmlUtil.escape(t.getCurrency()) %></p>
        <p>Status: <span class="badge badge-<%= t.getStatus().name().toLowerCase() %>"><%= HtmlUtil.escape(t.getStatus().name()) %></span></p>
    </div>

    <% if (scoringResult != null && !scoringResult.getEvaluations().isEmpty()) { %>
    <section class="panel">
        <h3>Rule Scoring Breakdown</h3>
        <div class="table-scroll">
            <table>
                <thead>
                <tr><th>Rule</th><th>Weight</th><th>Raw</th><th>Weighted</th><th>Outcome</th></tr>
                </thead>
                <tbody>
                <% for (RiskScoringEngine.RuleEvaluation ev : scoringResult.getEvaluations()) { %>
                    <tr>
                        <td>
                            <strong><%= HtmlUtil.escape(ev.getRuleName()) %></strong><br>
                            <span class="hint"><%= HtmlUtil.escape(ev.getExplanation()) %></span>
                        </td>
                        <td><%= String.format("%.0f%%", ev.getWeight() * 100) %></td>
                        <td><%= String.format("%.1f", ev.getRawScore()) %></td>
                        <td><%= String.format("%.1f", ev.getWeightedScore()) %></td>
                        <td>
                            <span class="badge <%= ev.isTriggered() ? "badge-fraud" : "badge-safe" %>">
                                <%= ev.isTriggered() ? "Triggered" : "Pass" %>
                            </span>
                        </td>
                    </tr>
                <% } %>
                </tbody>
            </table>
        </div>
    </section>
    <% } %>

    <div class="action-row">
        <a class="link-btn" href="<%= request.getContextPath() %>/transactions/detail?id=<%= t.getId() %>">Inspect Case #<%= t.getId() %> &rarr;</a>
        <a class="link-btn" href="<%= request.getContextPath() %>/transaction/new">Evaluate another &rarr;</a>
        <a class="link-btn" href="<%= request.getContextPath() %>/dashboard">Back to dashboard &rarr;</a>
    </div>
</main>
<script src="<%= request.getContextPath() %>/js/app.js"></script>
</body>
</html>
