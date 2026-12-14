package com.silverithm.vehicleplacementsystem.config;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 새 표가 기존 표와 같은 문자 비교 규칙(utf8mb4_unicode_ci)으로 만들어지는지 본다.
 * 'DEFAULT CHARSET = utf8mb4' 만 적으면 MySQL 8 은 utf8mb4_0900_ai_ci 로 만들고,
 * 기존 표와 문자열을 비교하는 쿼리가 'Illegal mix of collations' 로 실패한다(2026-12-14 결재 목록 500).
 */
class MigrationCollationTest {

    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

    /** 이미 운영에 적용돼 고칠 수 없는 파일 — 뒤 마이그레이션(V1.123.10)이 맞췄거나 비교에 쓰이지 않는 표. */
    private static final Set<String> APPLIED_BEFORE_FIX = Set.of(
            "V1.78.0__Create_Schedule_Category_Settings.sql",
            "V1.122.3__Approval_Doc_Bodies.sql",
            "V1.123.1__Approval_Delegations.sql",
            "V1.123.4__Approval_Audit_Logs.sql",
            "V1.123.8__Approval_Request_Links.sql");

    private static final Pattern CHARSET = Pattern.compile("(?i)CHARSET\\s*=?\\s*utf8mb4");
    private static final Pattern UNICODE_COLLATE = Pattern.compile("(?i)COLLATE\\s*=?\\s*utf8mb4_unicode_ci");

    @Test
    void charsetIsAlwaysPairedWithUnicodeCollation() throws Exception {
        List<String> offenders;
        try (Stream<Path> files = Files.list(MIGRATIONS)) {
            offenders = files
                    .filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .filter(p -> !APPLIED_BEFORE_FIX.contains(p.getFileName().toString()))
                    .filter(p -> {
                        try {
                            String sql = Files.readString(p, UTF_8);
                            return CHARSET.matcher(sql).find() && !UNICODE_COLLATE.matcher(sql).find();
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .map(p -> p.getFileName().toString())
                    .sorted()
                    .toList();
        }
        assertThat(offenders)
                .as("CHARSET utf8mb4 를 적은 마이그레이션은 COLLATE utf8mb4_unicode_ci 도 함께 적어야 한다")
                .isEmpty();
    }

    @Test
    void newApprovalTablesAreConvertedToUnicodeCollation() throws Exception {
        String sql = Files.readString(MIGRATIONS.resolve("V1.123.10__Approval_New_Tables_Unicode_Collation.sql"), UTF_8);
        for (String table : List.of("approval_delegations", "approval_audit_logs",
                "approval_request_doc_bodies", "approval_request_links")) {
            assertThat(sql).contains("ALTER TABLE " + table
                    + " CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;");
        }
    }
}
