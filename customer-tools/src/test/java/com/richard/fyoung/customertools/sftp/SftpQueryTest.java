package com.richard.fyoung.customertools.sftp;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SftpQueryTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 28);
    private static final long MIDNIGHT = Instant.parse("2026-12-27T16:00:00Z").toEpochMilli();

    @Test
    void modifiedDateUsesInclusiveBoundariesInBusinessZone() {
        List<SftpEntry> entries = List.of(
                file("/before", MIDNIGHT - 1), file("/start", MIDNIGHT),
                file("/end", MIDNIGHT + 86_399_999), file("/after", MIDNIGHT + 86_400_000));
        assertThat(query("MODIFIED").filter(entries).entries()).extracting(SftpEntry::name)
                .containsExactly("end", "start");
    }

    @Test
    void filenameMatchesSeparatedAndCompactDatesButNotInvalidDatesOrLongOrderNumbers() {
        List<SftpEntry> entries = List.of(file("/bill_20261228.dat", 1), file("/2026-12-28.csv", 2),
                file("/20260230_2026_12_28.txt", 3), file("/20261228123.dat", 4), file("/20261229.txt", 5));
        assertThat(query("FILENAME").filter(entries).entries()).extracting(SftpEntry::name)
                .containsExactly("20260230_2026_12_28.txt", "2026-12-28.csv", "bill_20261228.dat");
    }

    @Test
    void directoryDateMatchesAncestorsAndTemplatesStayInsideRoot() {
        for (String template : List.of("/data/{yyyyMMdd}/", "/data/{yyyy-MM-dd}", "/data/{yyyy}/{MM}/{dd}")) {
            String path = SftpQuery.directory(template, DATE);
            assertThat(query("DIRECTORY").filter(List.of(file(path + "/账单.txt", 0),
                    file("/other/20261228.txt", 0))).entries()).extracting(SftpEntry::path)
                    .containsExactly(path + "/账单.txt");
        }
        assertThatThrownBy(() -> SftpQuery.directory("/../{yyyyMMdd}", DATE)).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> SftpQuery.directory("/{yyyyMMdd}/{unknown}", DATE)).isInstanceOf(SftpFailure.class);
    }

    @Test
    void filterBeforeStablePaginationAndRetainPageCountForOutOfRangePages() {
        List<SftpEntry> entries = List.of(file("/b_pay.csv", 5), file("/.pay.csv", 7), file("/z_Pay.csv", 3),
                file("/a_pay.csv", 5), file("/other.csv", 4), file("/z_pay.CSV", 1), file("/pay.txt", 6));
        SftpPage page = page(2).filter(entries);
        assertThat(page.total()).isEqualTo(3);
        assertThat(page.entries()).extracting(SftpEntry::name).containsExactly("b_pay.csv");
        assertThat(page(Integer.MAX_VALUE).filter(entries)).isEqualTo(new SftpPage(List.of(), 3));
        assertThatThrownBy(() -> page(0)).isInstanceOf(SftpFailure.class);
    }

    @Test
    void rejectsUnsafePathsAndOutboundAddresses() {
        for (String path : List.of("", "//", "/a//b", "../a", "/./a", "/a/..", "/a*", "/a?", "/a\\b",
                "/a\nb", "/" + "x".repeat(2048), "/" + "账".repeat(1400))) {
            assertThatThrownBy(() -> SftpPaths.path(path)).isInstanceOf(SftpFailure.class);
        }
        assertThat(SftpPaths.path("/账单/")).isEqualTo("/账单");
        for (String address : List.of("127.0.0.1", "10.0.0.1", "::1", "::ffff:127.0.0.1", "fd00::1", "100.64.0.1")) {
            assertThatThrownBy(() -> SftpTarget.resolve(address, new SftpAllowlist(true, Set.of()))).isInstanceOf(SftpFailure.class);
        }
        for (String address : List.of("169.254.169.254", "fe80::1", "0.0.0.0", "::", "224.0.0.1")) {
            assertThatThrownBy(() -> SftpTarget.resolve(address, new SftpAllowlist(true, Set.of(address)))).isInstanceOf(SftpFailure.class);
        }
        assertThat(SftpTarget.resolve("10.0.0.1", new SftpAllowlist(true, Set.of("10.0.0.1")))).isEqualTo("10.0.0.1");
    }

    private static SftpQuery page(int page) {
        return new SftpQuery("Pay", ".CSV", 3L, 7L, null, null, null, "size", true, false, page, 1, false);
    }

    private static SftpQuery query(String mode) {
        return new SftpQuery(null, null, null, null, mode, DATE, DATE, "modifiedAt", true, false, 1, 10, false);
    }

    private static SftpEntry file(String path, long value) {
        return new SftpEntry(path, path.substring(path.lastIndexOf('/') + 1), false, value, value, "640", 1, 1);
    }
}
