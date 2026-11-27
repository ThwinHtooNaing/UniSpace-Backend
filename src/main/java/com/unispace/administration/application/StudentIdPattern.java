package com.unispace.administration.application;

import java.util.regex.Pattern;

final class StudentIdPattern {
    // A concatenation of ASCII literals and character classes with fixed counts and at most one range.
    private static final Pattern ATOM = Pattern.compile(
            "(?:[A-Za-z0-9_-]|\\[[A-Za-z0-9_-]+\\])(?:\\{([0-9]{1,2})(?:,([0-9]{1,2}))?\\})?");

    private StudentIdPattern() {}

    static Pattern compile(String input) {
        if (input == null || input.isEmpty() || input.length() > 512) throw invalid();
        int start = input.startsWith("^") && input.endsWith("$") ? 1 : 0;
        int end = input.length() - start;
        var matcher = ATOM.matcher(input);
        int minimum = 0;
        int maximum = 0;
        boolean variable = false;
        for (int cursor = start; cursor < end; cursor = matcher.end()) {
            if (!matcher.region(cursor, end).lookingAt()) throw invalid();
            int lower = matcher.group(1) == null ? 1 : Integer.parseInt(matcher.group(1));
            int upper = matcher.group(2) == null ? lower : Integer.parseInt(matcher.group(2));
            if (lower > upper || (lower != upper && variable)) throw invalid();
            variable |= lower != upper;
            minimum += lower;
            maximum += upper;
            if (maximum > 64) throw invalid();
        }
        if (minimum == 0) throw invalid();
        try {
            return Pattern.compile(input);
        } catch (IllegalArgumentException badSyntax) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Unsupported Student ID pattern");
    }
}
