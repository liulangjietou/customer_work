package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.resps.ScanResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Redis 的归档与擦除：会话状态是业务数据要归档，计数与缓存只擦除。 */
public class RedisTenantDataStore implements TenantDataStore {

    public static final String NAME = "runtime-state";

    private static final int SCAN_COUNT = 1000;
    private static final int DELETE_BATCH = 500;

    /**
     * 一组按前缀归属租户的键。
     *
     * @param archived 是否需要归档；缓存与计数只擦除
     * @param prefix   由租户编码得到完整键前缀，前缀必须以分隔符结尾，否则会命中编码更长的其他租户
     */
    public record KeyGroup(String name, JedisPool pool, boolean archived,
                           java.util.function.UnaryOperator<String> prefix) {
    }

    private final List<KeyGroup> groups;
    private final List<String> uncovered;
    private final ObjectMapper objectMapper;

    public RedisTenantDataStore(List<KeyGroup> groups, List<String> uncovered, ObjectMapper objectMapper) {
        this.groups = groups;
        this.uncovered = uncovered;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> uncovered() {
        return uncovered;
    }

    @Override
    public List<TenantDataItem> archive(String tenantId, TenantArchiveSink sink, Runnable checkpoint)
        throws Exception {
        List<TenantDataItem> items = new ArrayList<>();
        for (KeyGroup group : groups) {
            if (!group.archived()) {
                continue;
            }
            try (Jedis jedis = group.pool().getResource()) {
                List<String> keys = scan(jedis, group.prefix().apply(tenantId), checkpoint);
                if (keys.isEmpty()) {
                    items.add(TenantDataItem.empty(NAME, group.name(), TenantDataDisposition.ERASE, null));
                    continue;
                }
                long[] count = {0};
                TenantArchiveSink.WrittenEntry entry = sink.write(NAME + "/" + group.name() + ".jsonl", out -> {
                    for (String key : keys) {
                        checkpoint.run();
                        Map<String, Object> line = read(jedis, key);
                        if (line != null) {
                            out.write(objectMapper.writeValueAsBytes(line));
                            out.write('\n');
                            count[0]++;
                        }
                    }
                });
                items.add(new TenantDataItem(NAME, group.name(), TenantDataDisposition.ERASE,
                    count[0], entry.bytes(), entry.sha256(), null));
            }
        }
        return items;
    }

    @Override
    public List<TenantDataResidual> erase(String tenantId, Runnable checkpoint) {
        List<TenantDataResidual> residuals = new ArrayList<>();
        for (KeyGroup group : groups) {
            try (Jedis jedis = group.pool().getResource()) {
                String prefix = group.prefix().apply(tenantId);
                List<String> keys = scan(jedis, prefix, checkpoint);
                for (int from = 0; from < keys.size(); from += DELETE_BATCH) {
                    checkpoint.run();
                    jedis.unlink(keys.subList(from, Math.min(from + DELETE_BATCH, keys.size()))
                        .toArray(String[]::new));
                }
                residuals.add(new TenantDataResidual(NAME, group.name(),
                    group.archived() ? TenantDataDisposition.ERASE : TenantDataDisposition.ERASE_ONLY,
                    (long) scan(jedis, prefix, checkpoint).size(),
                    group.archived() ? null : "缓存或计数，不归档"));
            }
        }
        return residuals;
    }

    /** 返回去重并排序的键；SCAN 可能重复返回同一个键。 */
    private List<String> scan(Jedis jedis, String prefix, Runnable checkpoint) {
        TreeSet<String> keys = new TreeSet<>();
        ScanParams params = new ScanParams().match(escapeGlob(prefix) + "*").count(SCAN_COUNT);
        String cursor = ScanParams.SCAN_POINTER_START;
        do {
            checkpoint.run();
            ScanResult<String> page = jedis.scan(cursor, params);
            keys.addAll(page.getResult());
            cursor = page.getCursor();
        } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
        return List.copyOf(keys);
    }

    private Map<String, Object> read(Jedis jedis, String key) {
        String type = jedis.type(key);
        Object value = switch (type) {
            case "string" -> jedis.get(key);
            case "list" -> jedis.lrange(key, 0, -1);
            case "set" -> new TreeSet<>(jedis.smembers(key));
            case "hash" -> new TreeMap<>(jedis.hgetAll(key));
            // 列键之后、读取之前过期的键
            case "none" -> null;
            default -> throw new IllegalStateException("unsupported redis type: " + type);
        };
        if (value == null) {
            return null;
        }
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("key", key);
        line.put("type", type);
        line.put("value", value);
        return line;
    }

    private static String escapeGlob(String prefix) {
        return prefix.replaceAll("([\\\\*?\\[\\]])", "\\\\$1");
    }
}
