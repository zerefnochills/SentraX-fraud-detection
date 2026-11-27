package com.synapsecalyx.sentrax.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class HtmlUtilTest {

    @Test
    public void escapeNeutralizesHtmlAndQuoteCharacters() {
        assertEquals("", HtmlUtil.escape(null));
        assertEquals("&lt;script&gt;alert(&#x27;xss&#x27;)&lt;/script&gt;",
                HtmlUtil.escape("<script>alert('xss')</script>"));
        assertEquals("A &amp; B &quot;quoted&quot;",
                HtmlUtil.escape("A & B \"quoted\""));
    }

    @Test
    public void escapeCsvCellNeutralizesFormulasAndQuotesCommas() {
        assertEquals("", HtmlUtil.escapeCsvCell(null));
        assertEquals("'=CMD()", HtmlUtil.escapeCsvCell("=CMD()"));
        assertEquals("'+1+2", HtmlUtil.escapeCsvCell("+1+2"));
        assertEquals("'-100", HtmlUtil.escapeCsvCell("-100"));
        assertEquals("'@SUM(A1)", HtmlUtil.escapeCsvCell("@SUM(A1)"));
        assertEquals("\"Acme, \"\"Inc\"\"\"", HtmlUtil.escapeCsvCell("Acme, \"Inc\""));
    }
}
