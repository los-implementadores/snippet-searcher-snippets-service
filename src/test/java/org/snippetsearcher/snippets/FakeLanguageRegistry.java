package org.snippetsearcher.snippets;

import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.language.LanguageProperties;
import org.snippetsearcher.snippets.language.LanguageRegistry;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Routes every configured language to the {@link LanguageClient} mock of the test. */
@TestConfiguration
public class FakeLanguageRegistry {

  @Bean
  @Primary
  LanguageRegistry testLanguageRegistry(LanguageProperties properties, LanguageClient client) {
    return new LanguageRegistry(properties, (name, provider) -> client);
  }
}
