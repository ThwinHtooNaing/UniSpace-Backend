package com.unispace.administration.application;

import java.util.Locale;
import java.util.regex.Pattern;

public final class UniversityEmailDomain {
    private static final String LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
    public static final String SYNTAX = LABEL + "(?:\\." + LABEL + ")+";
    private static final Pattern DOMAIN = Pattern.compile(SYNTAX);
    private static final int MAX_LENGTH = 252; // A 254-character email needs at least one local character and '@'.

    private UniversityEmailDomain() {}

    public static String normalize(String domain) {
        return domain.strip().toLowerCase(Locale.ROOT);
    }

    static String validate(String input) {
        if (input == null || input.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        String domain = input.strip();
        if (domain.length() > MAX_LENGTH || !DOMAIN.matcher(domain).matches()
                || domain.substring(domain.lastIndexOf('.') + 1).chars().noneMatch(Character::isLetter)) {
            throw invalid();
        }
        return normalize(domain);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid university email domain");
    }
}
