package org.snippetsearcher.snippets.auth;

import org.snippetsearcher.snippets.observability.UserMdcFilter;

import org.snippetsearcher.snippets.execution.RunSocketConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Every endpoint except health requires a bearer JWT issued by the OAuth provider (Auth0). The
 * issuer and audience are configured through {@code spring.security.oauth2.resourceserver.jwt.*}.
 * The token subject is the user id used across services.
 */
@Configuration
public class SecurityConfig {

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http.csrf(csrf -> csrf.disable())
        .cors(Customizer.withDefaults())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers("/actuator/health")
                    .permitAll()
                    // The browser cannot send a token in a WebSocket handshake: the socket
                    // authenticates its first message (execution/RunSocketHandler)
                    .requestMatchers(HttpMethod.GET, RunSocketConfig.PATH)
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
        .addFilterAfter(new UserMdcFilter(), BearerTokenAuthenticationFilter.class)
        .build();
  }
}
