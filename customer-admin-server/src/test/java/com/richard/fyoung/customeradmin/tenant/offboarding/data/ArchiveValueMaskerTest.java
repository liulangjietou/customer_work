package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ArchiveValueMaskerTest {

    private final ObjectMapper json = new ObjectMapper();
    private final ArchiveValueMasker masker = new ArchiveValueMasker(json);

    @Test
    void maskJson_shouldMaskNestedCredentialsAndKeepOrdinaryValues() throws Exception {
        String masked = masker.maskJson("""
            {"models":[{"apiKey":"leak-1","maxTokens":4096,"enabled":true}],
             "apiKeys":["leak-2","leak-3"],"credentials":{"mine":"leak-4"},
             "transport":{"headers":{"X-Custom":"leak-5"},"env":{"ANY_NAME":"leak-6"}},
             "token":"leak-7","url":"https://example.com"}
            """, false);

        assertFalse(masked.contains("leak-"), masked);
        JsonNode root = json.readTree(masked);
        assertEquals(4096, root.at("/models/0/maxTokens").asInt());
        assertTrue(root.at("/models/0/enabled").asBoolean());
        assertEquals("https://example.com", root.path("url").asText());
        assertEquals(ArchiveValueMasker.MASK, root.at("/transport/headers/X-Custom").asText(), "保留键名便于客户重新配置");
    }

    @Test
    void maskJson_shouldMaskWholeValueOnlyWhenKnownSecretColumnCannotBeParsed() {
        assertEquals(ArchiveValueMasker.MASK, masker.maskJson("{broken apiKey=leak", true));
        assertEquals("普通文本", masker.maskJson("普通文本", false));
        assertEquals("", masker.maskJson("", true));
    }
}
