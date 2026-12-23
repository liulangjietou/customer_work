package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 导出 JSON 列时按键名遮盖凭据；归档包会离开平台，密文与令牌一律不外带。 */
final class ArchiveValueMasker {

    static final String MASK = "***MASKED***";

    private static final Pattern SENSITIVE_KEY = Pattern.compile(
        "(?i).*(password|passwd|secret|cipher|credential|api[_-]?key|private[_-]?key|access[_-]?key"
            + "|access[_-]?token|refresh[_-]?token|auth[_-]?token|bearer|authorization|cookie|signature|salt).*"
            + "|token");
    /** 请求头与环境变量的键名由用户自定，无法按名字判断，整组遮盖取值。 */
    private static final Pattern OPAQUE_GROUP = Pattern.compile("(?i)(extra[_-]?)?headers|env|environment");

    private final ObjectMapper objectMapper;

    ArchiveValueMasker(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** @param strict 该列已知可能含凭据：解析失败时整体遮盖，而不是原样导出 */
    String maskJson(String raw, boolean strict) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            maskNode(root);
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            return strict ? MASK : raw;
        }
    }

    private void maskNode(JsonNode node) {
        if (node instanceof ArrayNode array) {
            array.forEach(this::maskNode);
            return;
        }
        if (!(node instanceof ObjectNode object)) {
            return;
        }
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        for (String name : names) {
            JsonNode value = object.get(name);
            if (OPAQUE_GROUP.matcher(name).matches()
                || SENSITIVE_KEY.matcher(name).matches() && !value.isBoolean()) {
                object.set(name, maskAll(value));
            } else {
                maskNode(value);
            }
        }
    }

    private JsonNode maskAll(JsonNode value) {
        if (value instanceof ObjectNode object) {
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            names.forEach(name -> object.put(name, MASK));
            return object;
        }
        return value.isNull() || value.isEmpty() && value.isContainerNode()
            ? value : objectMapper.getNodeFactory().textNode(MASK);
    }
}
