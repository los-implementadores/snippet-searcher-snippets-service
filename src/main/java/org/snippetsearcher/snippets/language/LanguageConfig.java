package org.snippetsearcher.snippets.language;

import org.snippetsearcher.snippets.auth.BearerTokenPropagationInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import tools.jackson.databind.ObjectMapper;

@Configuration
public class LanguageConfig {

  @Bean
  LanguageRegistry languageRegistry(
      LanguageProperties properties,
      RestClient.Builder restClientBuilder,
      BearerTokenPropagationInterceptor tokenPropagation) {
    return new LanguageRegistry(
        properties,
        (name, provider) ->
            new HttpLanguageClient(
                name,
                restClientBuilder
                    .clone()
                    .baseUrl(provider.url())
                    .requestInterceptor(tokenPropagation)
                    .build()));
  }

  @Bean
  InteractiveRunClient interactiveRunClient(LanguageProperties properties, ObjectMapper json) {
    return new WebSocketInteractiveRunClient(properties, new StandardWebSocketClient(), json);
  }
}
