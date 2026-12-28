package com.richard.fyoung.customertools.sftp;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 先筛选、再稳定排序、最后分页。文件名按业务日期匹配，修改时间统一换算为北京时间。 */
public record SftpQuery(String name, String extension, Long minSize, Long maxSize,
                        String dateMode, LocalDate from, LocalDate to, String sort,
                        boolean descending, boolean hidden, int page, int pageSize, boolean refresh) {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern DATE = Pattern.compile("(?<![0-9])([0-9]{4})([-_/]?)([0-9]{2})\\2([0-9]{2})(?![0-9])");
    private static final String MODIFIED = "MODIFIED";
    private static final String DIRECTORY = "DIRECTORY";
    private static final String BY_TIME = "modifiedAt";

    public SftpQuery {
        if (page < 1 || pageSize < 1 || pageSize > 1000) {
            throw new SftpFailure("页码须从 1 开始，每页条数范围为 1 至 1000");
        }
        if (minSize != null && minSize < 0 || maxSize != null && maxSize < 0
                || minSize != null && maxSize != null && minSize > maxSize) {
            throw new SftpFailure("文件大小须为非负数，最小值不能超过最大值");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new SftpFailure("开始日期不能晚于结束日期");
        }
        name = lower(name);
        extension = lower(extension);
        if (extension.startsWith(".")) {
            extension = extension.substring(1);
        }
        dateMode = dateMode == null ? MODIFIED : dateMode;
        if (!List.of(MODIFIED, "FILENAME", DIRECTORY).contains(dateMode)) {
            throw new SftpFailure("日期规则须为修改时间、文件名或目录");
        }
        sort = sort == null ? BY_TIME : sort;
    }

    /** 展开业务日期目录，不允许模板嵌入任意表达式。 */
    public static String directory(String template, LocalDate date) {
        if (template == null || date == null || !template.matches(".*(\\{yyyyMMdd}|\\{yyyy-MM-dd}|\\{yyyy}/\\{MM}/\\{dd}).*")) {
            throw new SftpFailure("目录模板请包含 {yyyyMMdd}、{yyyy-MM-dd} 或 {yyyy}/{MM}/{dd}");
        }
        String iso = date.toString();
        String path = template.replace("{yyyyMMdd}", date.format(DateTimeFormatter.BASIC_ISO_DATE))
                .replace("{yyyy-MM-dd}", iso).replace("{yyyy}/{MM}/{dd}", iso.replace('-', '/'));
        if (path.contains("{") || path.contains("}")) {
            throw new SftpFailure("目录模板含有不支持的占位符");
        }
        return SftpPaths.path(path);
    }

    SftpPage filter(List<SftpEntry> entries) {
        List<SftpEntry> matches = entries.stream()
                .filter(entry -> hidden || !entry.name().startsWith("."))
                .filter(entry -> name.isEmpty() || lower(entry.name()).contains(name))
                .filter(entry -> extension.isEmpty() || !entry.directory() && extension.equals(suffix(entry)))
                .filter(entry -> minSize == null || entry.size() >= minSize)
                .filter(entry -> maxSize == null || entry.size() <= maxSize)
                .filter(this::matchesDate)
                .sorted(order()).toList();
        int start = (int) Math.min(matches.size(), (long) (page - 1) * pageSize);
        return new SftpPage(List.copyOf(matches.subList(start, Math.min(start + pageSize, matches.size()))), matches.size());
    }

    private Comparator<SftpEntry> order() {
        Comparator<SftpEntry> comparator = switch (sort) {
            case BY_TIME -> Comparator.comparingLong(SftpEntry::modifiedAt);
            case "size" -> Comparator.comparingLong(SftpEntry::size);
            case "name" -> Comparator.comparing(SftpEntry::name, String.CASE_INSENSITIVE_ORDER);
            case "type" -> Comparator.comparing(SftpQuery::suffix);
            default -> throw new SftpFailure("排序方式仅支持修改时间、大小、名称或类型");
        };
        return Comparator.comparing(SftpEntry::directory).reversed()
                .thenComparing(descending ? comparator.reversed() : comparator)
                .thenComparing(SftpEntry::name);
    }

    private boolean matchesDate(SftpEntry entry) {
        if (from == null && to == null) {
            return true;
        }
        if (dateMode.equals(MODIFIED)) {
            return inRange(Instant.ofEpochMilli(entry.modifiedAt()).atZone(ZONE).toLocalDate());
        }
        String candidate = entry.name();
        if (dateMode.equals(DIRECTORY)) {
            candidate = entry.directory() ? entry.path() : entry.path().substring(0, entry.path().lastIndexOf('/'));
        }
        Matcher matcher = DATE.matcher(candidate);
        while (matcher.find()) {
            LocalDate date;
            try {
                date = LocalDate.of(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(3)),
                        Integer.parseInt(matcher.group(4)));
            } catch (DateTimeException ignored) {
                // 订单号等数字串可能恰好也有八位，继续匹配后续业务日期。
                continue;
            }
            if (inRange(date)) {
                return true;
            }
        }
        return false;
    }

    private boolean inRange(LocalDate date) {
        return (from == null || !date.isBefore(from)) && (to == null || !date.isAfter(to));
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static String suffix(SftpEntry entry) {
        int dot = entry.name().lastIndexOf('.');
        return dot < 1 ? "" : lower(entry.name().substring(dot + 1));
    }
}
