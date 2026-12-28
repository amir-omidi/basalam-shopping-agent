package com.basalam;

import com.basalam.util.HtmlEscaper;
import com.basalam.util.Redactor;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EscapingAndRedactionTest {
    @Test
    void escapesAllHtmlSpecialCharacters() {
        String raw = "<script>alert(\"x\")</script> & 'quote'";
        String escaped = HtmlEscaper.escape(raw);
        assertEquals("&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp; &#39;quote&#39;", escaped);
        assertFalse(escaped.contains("<script>"));
        assertEquals("", HtmlEscaper.escape(null));
    }

    @Test
    void redactsSensitiveFieldsRecursively() {
        JsonNode node = Json.parse("""
                {"id": 1, "mobile": "09120000000", "customer": {"postal_address": "secret address", "name": "Ali"},
                 "items": [{"title": "کتاب", "token": "abc", "credit_card": "1234"}]}
                """);
        JsonNode redacted = Redactor.redact(node);
        assertEquals("[REDACTED]", redacted.get("mobile").asText());
        assertEquals("[REDACTED]", redacted.get("customer").get("postal_address").asText());
        assertEquals("Ali", redacted.get("customer").get("name").asText());
        assertEquals("کتاب", redacted.get("items").get(0).get("title").asText());
        assertEquals("[REDACTED]", redacted.get("items").get(0).get("token").asText());
        assertEquals("[REDACTED]", redacted.get("items").get(0).get("credit_card").asText());
        assertTrue(Json.write(redacted).contains("[REDACTED]"));
    }
}
