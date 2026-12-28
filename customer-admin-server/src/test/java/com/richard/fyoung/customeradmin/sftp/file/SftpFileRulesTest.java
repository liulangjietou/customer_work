package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customeradmin.sftp.connection.SftpConnectionService;
import com.richard.fyoung.customeradmin.sftp.connection.SftpPermission;
import com.richard.fyoung.customertools.sftp.SftpClient;
import com.richard.fyoung.customertools.sftp.SftpEntry;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import com.richard.fyoung.customertools.sftp.SftpSession;
import com.richard.fyoung.customertools.sftp.preview.TextDocument;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SftpFileRulesTest {
    private static final String PATH = "/data.csv";

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void largeFileReadsOnlyOnePageAndSplitsOnLastCompleteRow() throws Exception {
        byte[] window = new byte[TextDocument.PAGE_SIZE + 1];
        Arrays.fill(window, (byte) 'a');
        int boundary = TextDocument.PAGE_SIZE - 20;
        window[boundary - 1] = '\n';
        try (var stream = new ByteArrayInputStream(window)) {
            var result = FilePreview.read(PATH, 1L << 30, 0, FilePreview.Options.FIRST, true, stream);
            assertThat(result.text()).hasSize(boundary).endsWith("\n");
            assertThat(result.nextOffset()).isEqualTo(boundary);
            assertThat(result.more()).isTrue();
            assertThat(result.editable()).isTrue();
            assertThat(stream.available()).isOne();
        }
    }

    @Test
    void binaryAndHistoryAreReadOnlyAndUnknownMediaCannotBeServedInline() throws Exception {
        var binary = FilePreview.read("/raw.dat", 3, 0, FilePreview.Options.FIRST, true,
            new ByteArrayInputStream(new byte[]{1, 0, 1}));
        assertThat(binary.kind()).isEqualTo("binary");
        assertThat(binary.editable()).isFalse();
        assertThat(FilePreview.mediaType("/code.html")).isNull();
        assertThat(FilePreview.mediaType("/active.svg")).isNull();
        assertThat(FilePreview.read(PATH, 1, 0, FilePreview.Options.FIRST, false,
            new ByteArrayInputStream(new byte[]{65})).editable()).isFalse();
    }

    @Test
    void invalidPathAndChangedDownloadAreRejected() {
        for (String path : new String[]{"/", "/a//b", "/folder/../file", "/.CW-SFTP-hidden", "/dir/.cw-sftp-x"}) {
            assertThatThrownBy(() -> SftpAccess.file(path)).isInstanceOf(SftpFailure.class);
        }
        var range = new SftpFileReader.Range(0, 2L, 100L, 50L);
        assertThatThrownBy(() -> range.check(120, 50)).isInstanceOf(SftpFailure.class);
        assertThatThrownBy(() -> range.check(100, 51)).isInstanceOf(SftpFailure.class);
    }

    @Test
    void cannotRenameIntoAnotherDirectoryOrMoveOverExistingAlias() {
        TenantContext.set("default");
        var connections = mock(SftpConnectionService.class);
        var client = mock(SftpClient.class);
        var session = mock(SftpSession.class);
        when(client.open(null, "default:1")).thenReturn(session);
        var service = new SftpOperations(new SftpAccess(connections, client), mock(VersionedFiles.class));
        assertThatThrownBy(() -> service.change(new SftpOperations.Change(1, PATH, "rename", "/other/file", null)))
            .isInstanceOf(SftpFailure.class).hasMessageContaining("移动");
        verify(session, never()).rename(any(), any());
        verify(connections).audit(1, "rename", PATH, false);
        assertThatThrownBy(() -> service.transfer(new SftpOperations.Transfer(1, PATH, 2, PATH, true, "overwrite")))
            .isInstanceOf(SftpFailure.class).hasMessageContaining("覆盖");
    }

    @Test
    void failedArchiveCannotReplaceTheOriginal() {
        var session = mock(SftpSession.class);
        var history = mock(FileHistory.class);
        var storage = mock(VersionStorage.class);
        var access = mock(SftpAccess.class);
        var files = new VersionedFiles(history, storage, access);
        when(session.stat(anyString())).thenAnswer(call -> entry(call.getArgument(0)));
        when(storage.save(any(), anyLong())).thenThrow(new SftpFailure("存储失败"));
        assertThatThrownBy(() -> files.commit(session, 1, "/tmp", PATH, "overwrite", "", null))
            .isInstanceOf(SftpFailure.class).hasMessageContaining("存储");
        verify(access).check(1, SftpPermission.EDIT);
        verify(session, never()).replace(any(), any());
    }

    @Test
    void lostRenameAcknowledgementKeepsBothSnapshotsAndDoesNotConfirm() {
        var session = mock(SftpSession.class);
        var history = mock(FileHistory.class);
        var storage = mock(VersionStorage.class);
        var files = new VersionedFiles(history, storage, mock(SftpAccess.class));
        var candidate = new VersionStorage.Snapshot("new", "abc", 1);
        var original = new VersionStorage.Snapshot("old", "def", 1);
        when(session.stat(anyString())).thenAnswer(call -> entry(call.getArgument(0)));
        when(storage.save(any(), anyLong())).thenReturn(candidate, original);
        when(history.prepare(1, PATH, original, candidate, "")).thenReturn(new FileHistory.Prepared(2, true));
        doThrow(new SftpFailure("断线")).when(session).replace("/tmp", PATH);
        assertThatThrownBy(() -> files.commit(session, 1, "/tmp", PATH, "overwrite", "", null))
            .isInstanceOf(SftpFailure.class).hasMessageContaining("断线");
        verify(history).prepare(1, PATH, original, candidate, "");
        verify(history, never()).confirm(eq(1L), eq(PATH), eq(2));
        verify(storage, never()).discard(any());
    }

    private static SftpEntry entry(String path) {
        return new SftpEntry(path, path.substring(1), false, 1, 1000, "644", 1, 1);
    }
}
