package com.richard.fyoung.customerwork.core.memory;

import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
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

        assertTrue(store.load(SUBJECT.scopeId()).isEmpty(), "清除之后，其它副本的残留不能把记忆写回去");
        assertFalse(Files.exists(path(serviceB, "ns/MEMORY.md")));
    }

    @Test
    void unknownLocalFiles_shouldYieldToStore_butBeImportedWhenStoreIsEmpty() throws IOException {
        write(serviceB, "ns/MEMORY.md", "来历不明的旧文件");
        write(serviceA, "ns/MEMORY.md", "首次导入");
        serviceA.sync(SUBJECT);
        assertTrue(store.load(SUBJECT.scopeId()).orElse("").contains("首次导入"));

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
        assertEquals("{\"MEMORY.md\":\"根目录记忆\"}", store.load(SUBJECT.scopeId()).orElse(null));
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

        @Override
        public void save(String scopeId, String content) {
            saveCount++;
            super.save(scopeId, content);
        }
    }
}
