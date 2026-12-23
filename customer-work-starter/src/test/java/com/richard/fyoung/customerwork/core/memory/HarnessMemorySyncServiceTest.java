package com.richard.fyoung.customerwork.core.memory;

import java.util.List;
import static org.junit.jupiter.api.Assertions.assertNull;
import java.util.OptionalLong;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分层记忆双向同步的规则：谁覆盖谁、什么时候不写、清除之后不会复活。
 * 两个 {@link HarnessMemorySyncService} 实例共用一个存储、各用各的工作区，对应两个副本。
 * @author owlzhangfq@gmail.com
 */
class HarnessMemorySyncServiceTest {

    private static final MemorySubjectKey SUBJECT = new MemorySubjectKey("default", MemorySubjectType.USER,
        "1001", MemorySubjectResolver.CUSTOMER_SERVICE_AGENT);

    @TempDir
    Path replicaA;
    @TempDir
    Path replicaB;

    private RecordingHarnessMemoryStore store;
    private HarnessMemorySyncService serviceA;
    private HarnessMemorySyncService serviceB;

    @BeforeEach
    void setUp() {
        store = new RecordingHarnessMemoryStore();
        serviceA = service(replicaA);
        serviceB = service(replicaB);
    }

    @Test
    void localMemory_shouldReachOtherReplica() throws IOException {
        write(serviceA, "ns/MEMORY.md", "偏好顺丰");
        write(serviceA, "ns/memory/2026-12-22.md", "今天退耳机");

        serviceA.sync(SUBJECT);
        serviceB.sync(SUBJECT);

        assertEquals("偏好顺丰", read(serviceB, "ns/MEMORY.md"));
        assertEquals("今天退耳机", read(serviceB, "ns/memory/2026-12-22.md"));
    }

    /** 多租户下框架目录名取的是租户，同租户两个用户的相对路径完全一样，只能靠各自的工作区隔开。 */
    @Test
    void sameTenantUsers_shouldNotShareMemory() throws IOException {
        MemorySubjectKey other = new MemorySubjectKey("default", MemorySubjectType.USER,
            "1002", MemorySubjectResolver.CUSTOMER_SERVICE_AGENT);
        write(serviceA, "default/MEMORY.md", "甲住杭州");
        serviceA.sync(SUBJECT);

        serviceA.sync(other);
        assertEquals("", serviceA.view(other));

        Path otherFile = serviceA.workspaceOf(other).resolve("default/MEMORY.md");
        Files.createDirectories(otherFile.getParent());
        Files.writeString(otherFile, "乙住北京");
        serviceA.sync(other);
        serviceA.sync(SUBJECT);
        assertEquals("甲住杭州", serviceA.view(SUBJECT));
        assertEquals("乙住北京", serviceA.view(other));

        serviceA.erase(SUBJECT);
        assertEquals("乙住北京", Files.readString(otherFile), "清除一个用户不能动到另一个用户");
    }

    @Test
    void unchangedLocal_shouldNotWriteStore_andShouldTakeRemoteUpdate() throws IOException {
        write(serviceA, "ns/MEMORY.md", "第一版");
        serviceA.sync(SUBJECT);
        serviceA.sync(SUBJECT);
        assertEquals(1, store.saveCount, "内容没变就不该写库");

        serviceB.sync(SUBJECT);
        write(serviceB, "ns/MEMORY.md", "第二版");
        serviceB.sync(SUBJECT);
        serviceA.sync(SUBJECT);

        assertEquals("第二版", read(serviceA, "ns/MEMORY.md"), "本地没变时，别的副本写入的新内容要取回来");
        assertEquals(2, store.saveCount);
    }

    @Test
    void fileRemovedRemotely_shouldBeRemovedLocally() throws IOException {
        write(serviceA, "ns/MEMORY.md", "画像");
        write(serviceA, "ns/memory/old.md", "旧要点");
        serviceA.sync(SUBJECT);
        serviceB.sync(SUBJECT);
        Files.delete(path(serviceA, "ns/memory/old.md"));
        serviceA.sync(SUBJECT);

        serviceB.sync(SUBJECT);

        assertFalse(Files.exists(path(serviceB, "ns/memory/old.md")));
    }

    @Test
    void erasedElsewhere_shouldNotBeWrittenBack() throws IOException {
        write(serviceA, "ns/MEMORY.md", "住址");
        serviceA.sync(SUBJECT);
        serviceB.sync(SUBJECT);
        write(serviceB, "ns/MEMORY.md", "住址与新内容");

        serviceA.erase(SUBJECT);
        serviceB.sync(SUBJECT);

        assertEquals("", serviceB.view(SUBJECT), "清除之后，其它副本的残留不能把记忆写回去");
        assertFalse(Files.exists(path(serviceB, "ns/MEMORY.md")));
    }

    /** 审查中复现的场景：甲改画像，乙基于旧画像只加日记，乙后同步不能把画像改回旧值。 */
    @Test
    void changesToDifferentFiles_shouldBothSurvive() throws IOException {
        write(serviceA, "ns/MEMORY.md", "旧画像");
        syncBoth();
        write(serviceA, "ns/MEMORY.md", "新画像");
        write(serviceB, "ns/memory/2026-12-23.md", "乙新增的日记");

        serviceA.sync(SUBJECT);
        serviceB.sync(SUBJECT);
        serviceA.sync(SUBJECT);

        for (HarnessMemorySyncService service : List.of(serviceA, serviceB)) {
            assertEquals("新画像", read(service, "ns/MEMORY.md"));
            assertEquals("乙新增的日记", read(service, "ns/memory/2026-12-23.md"));
        }
    }

    @Test
    void sameDailyFileAppendedOnBothSides_shouldKeepBothParts() throws IOException {
        write(serviceA, "ns/memory/2026-12-23.md", "早上\n");
        syncBoth();
        write(serviceA, "ns/memory/2026-12-23.md", "早上\n甲\n");
        write(serviceB, "ns/memory/2026-12-23.md", "早上\n乙\n");

        syncBoth();

        assertEquals("早上\n甲\n乙\n", read(serviceB, "ns/memory/2026-12-23.md"));
    }

    @Test
    void sameFileRewrittenOnBothSides_shouldKeepLoserForRecovery() throws IOException {
        write(serviceA, "ns/MEMORY.md", "旧画像");
        syncBoth();
        write(serviceA, "ns/MEMORY.md", "甲整理的画像");
        write(serviceB, "ns/MEMORY.md", "乙整理的画像");

        syncBoth();

        assertEquals("甲整理的画像", read(serviceB, "ns/MEMORY.md"), "先写入存储的为准");
        assertTrue(store.load(SUBJECT.scopeId()).conflicts().contains("乙整理的画像"), "另一份要能找回来");
        assertEquals("甲整理的画像\n\n乙整理的画像", serviceA.view(SUBJECT), "本人查看时不能漏掉未采用的内容");

        serviceA.erase(SUBJECT);
        assertNull(store.load(SUBJECT.scopeId()).conflicts(), "清除时冲突记录也要一起删");
    }

    @Test
    void storeChangedBetweenReadAndSave_shouldMergeAgain() throws IOException {
        write(serviceA, "ns/MEMORY.md", "旧画像");
        syncBoth();
        write(serviceA, "ns/MEMORY.md", "新画像");
        write(serviceB, "ns/memory/a.md", "日记");
        store.beforeSave = () -> serviceA.sync(SUBJECT);

        serviceB.sync(SUBJECT);

        assertEquals("新画像\n\n日记", serviceB.view(SUBJECT));
    }

    /** 同步途中后台任务又往同一个文件追加：不能覆盖新内容，下一次同步也不能把已保存的部分再追加一遍。 */
    @Test
    void appendedWhileSaving_shouldNotDuplicateSavedPart() throws IOException {
        write(serviceA, "ns/memory/a.md", "一\n");
        serviceA.sync(SUBJECT);
        write(serviceA, "ns/memory/a.md", "一\n二\n");
        store.beforeSave = () -> writeUnchecked(serviceA, "ns/memory/a.md", "一\n二\n三\n");

        serviceA.sync(SUBJECT);
        assertEquals("一\n二\n三\n", read(serviceA, "ns/memory/a.md"));
        serviceA.sync(SUBJECT);

        assertEquals("一\n二\n三", serviceA.view(SUBJECT));
        assertEquals("一\n二\n三\n", read(serviceA, "ns/memory/a.md"));
    }

    @Test
    void erasedWhileOtherReplicaIsSaving_shouldStayErased() throws IOException {
        write(serviceA, "ns/MEMORY.md", "住址");
        syncBoth();
        write(serviceB, "ns/MEMORY.md", "住址与新内容");
        store.beforeSave = () -> serviceA.erase(SUBJECT);

        serviceB.sync(SUBJECT);

        assertEquals("", serviceB.view(SUBJECT));
        assertFalse(Files.exists(path(serviceB, "ns/MEMORY.md")));
    }

    /** 清除后本人又开始使用：新记忆正常保存，旧副本仍不能借合并把旧内容带回来。 */
    @Test
    void newMemoryAfterErasure_shouldNotReviveOldContent() throws IOException {
        write(serviceA, "ns/MEMORY.md", "住址");
        syncBoth();
        write(serviceB, "ns/memory/old.md", "清除前的日记");
        serviceA.erase(SUBJECT);
        serviceA.sync(SUBJECT);
        write(serviceA, "ns/MEMORY.md", "清除后的新画像");
        serviceA.sync(SUBJECT);

        serviceB.sync(SUBJECT);

        assertEquals("清除后的新画像", serviceB.view(SUBJECT));
        assertFalse(Files.exists(path(serviceB, "ns/memory/old.md")));
    }

    /** 清除时后台任务还没写完：晚到的文件没有同步标记，也不能当成新记忆导入。 */
    @Test
    void lateBackgroundWriteAfterErasure_shouldBeDiscarded() throws IOException {
        write(serviceA, "ns/MEMORY.md", "住址");
        serviceA.sync(SUBJECT);
        serviceA.erase(SUBJECT);
        write(serviceA, "ns/MEMORY.md", "后台任务晚到的住址");

        serviceA.sync(SUBJECT);

        assertEquals("", serviceA.view(SUBJECT));
        assertFalse(Files.exists(path(serviceA, "ns/MEMORY.md")));
    }

    /** 从未保存过就清除（例如直接撤回授权）：其它副本尚未上传的内容同样作废。 */
    @Test
    void erasureBeforeFirstSave_shouldAlsoInvalidateOtherReplica() throws IOException {
        serviceB.sync(SUBJECT);
        write(serviceB, "ns/MEMORY.md", "还没上传的住址");

        serviceA.erase(SUBJECT);
        serviceB.sync(SUBJECT);

        assertEquals("", serviceB.view(SUBJECT));
    }

    @Test
    void legacyMarker_shouldTakeStoredVersion() throws IOException {
        write(serviceA, "ns/MEMORY.md", "存储里的画像");
        serviceA.sync(SUBJECT);
        write(serviceB, "ns/MEMORY.md", "升级前的旧文件");
        write(serviceB, ".synced", "0f343b0931126a20f133d67c2b018a3b");

        serviceB.sync(SUBJECT);

        assertEquals("存储里的画像", read(serviceB, "ns/MEMORY.md"));
    }

    @Test
    void unknownLocalFiles_shouldYieldToStore_butBeImportedWhenStoreIsEmpty() throws IOException {
        write(serviceB, "ns/MEMORY.md", "来历不明的旧文件");
        write(serviceA, "ns/MEMORY.md", "首次导入");
        serviceA.sync(SUBJECT);
        assertTrue(serviceA.view(SUBJECT).contains("首次导入"));

        serviceB.sync(SUBJECT);

        assertEquals("首次导入", read(serviceB, "ns/MEMORY.md"));
    }

    @Test
    void onlyMemoryFiles_shouldBeSynced() throws IOException {
        write(serviceA, "ns/agents/a/sessions/s.log.jsonl", "会话日志");
        write(serviceA, "plans/plan.md", "计划");
        write(serviceA, "ns/memory/archive/2026-01-01.md", "已归档");
        serviceA.sync(SUBJECT);
        assertEquals(0, store.saveCount);

        write(serviceA, "MEMORY.md", "根目录记忆");
        serviceA.sync(SUBJECT);
        assertEquals("{\"MEMORY.md\":\"根目录记忆\"}", store.load(SUBJECT.scopeId()).content());
    }

    @Test
    void view_shouldPutCuratedMemoryFirst() throws IOException {
        assertEquals("", serviceA.view(SUBJECT));
        write(serviceA, "a/memory/2026-12-22.md", "今日要点\n");
        write(serviceA, "b/MEMORY.md", "整理后的画像\n");
        serviceA.sync(SUBJECT);

        assertEquals("整理后的画像\n\n今日要点", serviceA.view(SUBJECT));
    }

    private HarnessMemorySyncService service(Path workspace) {
        CustomerWorkProperties properties = new CustomerWorkProperties();
        properties.getHarness().setWorkspaceDir(workspace.toString());
        return new HarnessMemorySyncService(store, properties);
    }

    private static void writeUnchecked(HarnessMemorySyncService service, String file, String content) {
        try {
            write(service, file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void syncBoth() {
        serviceA.sync(SUBJECT);
        serviceB.sync(SUBJECT);
    }

    private static Path path(HarnessMemorySyncService service, String relative) {
        return service.workspaceOf(SUBJECT).resolve(relative);
    }

    private static void write(HarnessMemorySyncService service, String relative, String content) throws IOException {
        Files.createDirectories(path(service, relative).getParent());
        Files.writeString(path(service, relative), content);
    }

    private static String read(HarnessMemorySyncService service, String relative) throws IOException {
        return Files.readString(path(service, relative));
    }

    /** 计数版进程内存储：用于断言没有发生多余写入。 */
    private static class RecordingHarnessMemoryStore extends InMemoryHarnessMemoryStore {
        private int saveCount;
        /** 只执行一次：模拟读取之后、写入之前其它副本抢先动了存储。 */
        private Runnable beforeSave;

        @Override
        public synchronized OptionalLong save(String scopeId, long expectedVersion, String content, String conflicts) {
            saveCount++;
            Runnable before = beforeSave;
            beforeSave = null;
            if (before != null) {
                before.run();
            }
            return super.save(scopeId, expectedVersion, content, conflicts);
        }
    }
}
