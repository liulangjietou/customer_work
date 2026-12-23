package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class ArchivedLineVerifierTest {

    @Test
    void verify_shouldAcceptRemovedLines() throws Exception {
        assertEquals(Set.of(), verify("{\"id\":2}\n"));
    }

    @Test
    void verify_shouldReportAddedOrChangedLines() throws Exception {
        assertEquals(Set.of("a.jsonl"), verify("{\"id\":1}\n{\"id\":3}\n"));
        assertEquals(Set.of("a.jsonl"), verify("{\"id\":1,\"v\":2}\n"));
    }

    private Set<String> verify(String current) throws IOException {
        ArchivedLineVerifier verifier = ArchivedLineVerifier.load(
            new ByteArrayInputStream(zip("{\"id\":1}\n{\"id\":2}\n")), Set.of("a.jsonl"));
        OutputStream entry = verifier.openEntry("a.jsonl");
        // 逐字节写入，验证一行被拆进多次写入时摘要仍然一致
        for (byte value : current.getBytes(StandardCharsets.UTF_8)) {
            entry.write(value);
        }
        return verifier.drifted();
    }

    private static byte[] zip(String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("a.jsonl"));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }
}
