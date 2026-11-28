package com.shoes.service;

import com.shoes.infrastructure.tikv.JsonCodec;
import com.shoes.infrastructure.tikv.KvEntry;
import com.shoes.infrastructure.tikv.KvPrefixScanner;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class DatabaseQueryService {
    private static final Set<String> ALLOWED_PREFIXES = Set.of(
        "product:", "inv:", "order:", "order_status:", "payment:", "idx:"
    );

    private final KvPrefixScanner scanner;
    private final JsonCodec codec;

    public DatabaseQueryService(KvPrefixScanner scanner, JsonCodec codec) {
        this.scanner = scanner;
        this.codec = codec;
    }

    public DatabaseQueryResponse execute(String level, String prefix, String search, int limit) {
        String normalizedPrefix = prefix == null ? "" : prefix.trim();
        if (!ALLOWED_PREFIXES.stream().anyMatch(normalizedPrefix::startsWith)) {
            throw new IllegalArgumentException("Prefix không được phép. Chỉ hỗ trợ: product:, inv:, order:, order_status:, payment:, idx:");
        }
        String normalizedLevel = level == null ? "BASIC" : level.trim().toUpperCase();
        int levelLimit;
        String description;
        switch (normalizedLevel) {
            case "INTERMEDIATE" -> {
                levelLimit = 100;
                description = "Lọc và sắp xếp key theo thứ tự bảng chữ cái";
            }
            case "ADVANCED" -> {
                levelLimit = 500;
                description = "Tìm kiếm toàn văn trên key và value, tối đa 500 bản ghi";
            }
            default -> {
                normalizedLevel = "BASIC";
                levelLimit = 25;
                description = "Đọc trực tiếp theo prefix, tối đa 25 bản ghi";
            }
        }
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? levelLimit : limit, levelLimit));
        java.util.stream.Stream<Row> rowStream = scanner.scanPrefix(normalizedPrefix).stream()
            .filter(entry -> matches(entry, search))
            .limit(safeLimit)
            .map(entry -> new Row(entry.key(), valueAsText(entry), 2));
        List<Row> rows;
        if ("BASIC".equals(normalizedLevel)) {
            rows = rowStream.toList();
        } else {
            rows = rowStream.sorted(Comparator.comparing(Row::key)).toList();
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("prefix", normalizedPrefix);
        summary.put("level", normalizedLevel);
        summary.put("matchedRows", rows.size());
        summary.put("search", search == null ? "" : search);
        summary.put("limit", levelLimit);
        summary.put("description", description);
        return new DatabaseQueryResponse(summary, rows);
    }

    private boolean matches(KvEntry entry, String search) {
        if (search == null || search.isBlank()) return true;
        String needle = search.trim().toLowerCase();
        return entry.key().toLowerCase().contains(needle)
            || valueAsText(entry).toLowerCase().contains(needle);
    }

    private String valueAsText(KvEntry entry) {
        try {
            return codec.decode(entry.value(), Object.class).toString();
        } catch (Exception ignored) {
            return new String(entry.value(), StandardCharsets.UTF_8);
        }
    }

    public record Row(String key, String value, int valueType) {}
    public record DatabaseQueryResponse(Map<String, Object> summary, List<Row> rows) {}
}
