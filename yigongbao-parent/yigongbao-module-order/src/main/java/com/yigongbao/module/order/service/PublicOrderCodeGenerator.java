package com.yigongbao.module.order.service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class PublicOrderCodeGenerator {
    private static final String CHECK_LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final DateTimeFormatter ISSUE_MONTH = DateTimeFormatter.ofPattern("yyMM", Locale.ROOT);
    private final SecureRandom random = new SecureRandom();

    public String generate(LocalDateTime issuedAt) {
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            suffix.append(2 + random.nextInt(8));
        }
        return format(issuedAt.format(ISSUE_MONTH), suffix.toString());
    }

    static String format(String month, String suffix) {
        // Keep this checksum in sync with sql/local-recode-joye-order-code.sql.
        int index = (int) (Long.parseLong(month + suffix) % CHECK_LETTERS.length());
        return "JOYE" + month + CHECK_LETTERS.charAt(index) + suffix;
    }
}
