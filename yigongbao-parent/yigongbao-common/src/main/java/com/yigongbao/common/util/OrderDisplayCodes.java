package com.yigongbao.common.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class OrderDisplayCodes {
    private OrderDisplayCodes() {}

    /** The caller verifies that the stored prefix belongs to this order. */
    public static String packageCode(String publicCode, String storedCode, Integer sequence) {
        if (publicCode == null || publicCode.isBlank()) return null;
        if (storedCode != null) {
            int dash = storedCode.lastIndexOf('-');
            String suffix = storedCode.substring(dash + 1);
            if (dash > 0 && suffix.matches("[0-9]{1,9}")) {
                return publicCode + "-" + suffix;
            }
        }
        return sequence != null && sequence >= 0 && sequence <= 999999999 ? publicCode + "-" + sequence : null;
    }

    public static String fileName(String name, String realCode, String publicCode) {
        if (name == null || realCode == null || realCode.isBlank() || realCode.equals(publicCode)) return name;
        // A filename can join a model prefix directly to a numeric order code.
        String adjacent = realCode.chars().allMatch(Character::isDigit) ? "[0-9]" : "[A-Za-z0-9]";
        Pattern token = Pattern.compile("(?<!" + adjacent + ")" + Pattern.quote(realCode) + "(?!" + adjacent + ")");
        return token.matcher(name).replaceAll(Matcher.quoteReplacement(publicCode == null ? "" : publicCode));
    }
}
