package org.snippetsearcher.snippets.language;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import org.snippetsearcher.snippets.shared.BadRequestException;

/** Resolves the {@link LanguageClient} that handles a given language and version. */
public class LanguageRegistry {

  private final Map<String, Entry> languages;

  public LanguageRegistry(
      LanguageProperties properties,
      BiFunction<String, LanguageProperties.Provider, LanguageClient> clientFactory) {
    this.languages =
        properties.providers().entrySet().stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    entry -> normalize(entry.getKey()),
                    entry ->
                        new Entry(
                            new SupportedLanguage(
                                normalize(entry.getKey()),
                                entry.getValue().extension(),
                                entry.getValue().versions()),
                            clientFactory.apply(entry.getKey(), entry.getValue()))));
  }

  /**
   * Returns the canonical name of the language after checking the version is supported.
   *
   * @throws BadRequestException if the language or the version are not supported
   */
  public String requireSupported(String language, String version) {
    SupportedLanguage supported = entry(language).language();
    if (!supported.versions().contains(version)) {
      throw new BadRequestException(
          "Version '"
              + version
              + "' of "
              + supported.name()
              + " is not supported. Supported versions: "
              + supported.versions());
    }
    return supported.name();
  }

  public LanguageClient clientFor(String language) {
    return entry(language).client();
  }

  public String extensionOf(String language) {
    return entry(language).language().extension();
  }

  public List<SupportedLanguage> supportedLanguages() {
    return languages.values().stream()
        .map(Entry::language)
        .sorted(Comparator.comparing(SupportedLanguage::name))
        .toList();
  }

  private Entry entry(String language) {
    Entry entry = language == null ? null : languages.get(normalize(language));
    if (entry == null) {
      throw new BadRequestException(
          "Language '" + language + "' is not supported. Supported: " + languages.keySet());
    }
    return entry;
  }

  private static String normalize(String language) {
    return language.trim().toLowerCase(Locale.ROOT);
  }

  private record Entry(SupportedLanguage language, LanguageClient client) {}
}
