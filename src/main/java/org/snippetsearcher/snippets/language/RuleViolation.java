package org.snippetsearcher.snippets.language;

/**
 * A language rule a snippet breaks, with the position where it happens. Used both for parse errors
 * (invalid snippet) and lint findings (non compliant snippet).
 */
public record RuleViolation(String rule, String message, int line, int column) {}
