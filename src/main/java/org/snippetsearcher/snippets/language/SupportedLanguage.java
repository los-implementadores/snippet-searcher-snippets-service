package org.snippetsearcher.snippets.language;

import java.util.List;

public record SupportedLanguage(String name, String extension, List<String> versions) {}
