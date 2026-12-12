package org.snippetsearcher.snippets.execution;

import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyMap;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.language.InteractiveRunClient;
import org.snippetsearcher.snippets.snippet.Snippet;
import org.snippetsearcher.snippets.snippet.SnippetDetails;
import org.snippetsearcher.snippets.snippet.SnippetMetadata;
import org.snippetsearcher.snippets.snippet.SnippetService;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

class RunSocketRaceTest {
  @Test
  void browserClosingDuringStartMustCloseTheNewChannel() throws Exception {
    var decoder = mock(JwtDecoder.class);
    var snippets = mock(SnippetService.class);
    var runs = mock(InteractiveRunClient.class);
    var channel = mock(InteractiveRunClient.Channel.class);
    var browser = mock(WebSocketSession.class);
    var id = UUID.randomUUID();
    when(browser.getId()).thenReturn("browser-1");
    when(browser.getUri()).thenReturn(URI.create("ws://localhost/snippets/" + id + "/run"));
    when(decoder.decode("token"))
        .thenReturn(Jwt.withTokenValue("token").header("alg", "none").subject("owner").build());
    when(snippets.get("owner", id))
        .thenReturn(
            new SnippetDetails(
                new Snippet(id, "owner", new SnippetMetadata("name", null, "printscript", "1.1")),
                "println(1);"));
    var handler = new RunSocketHandler(decoder, snippets, runs, new ObjectMapper());
    when(runs.start(anyString(), anyString(), anyString(), anyMap(), anyString(), any()))
        .thenAnswer(
            call -> {
              handler.afterConnectionClosed(browser, CloseStatus.NORMAL);
              return channel;
            });
    handler.afterConnectionEstablished(browser);
    handler.handleTextMessage(browser, new TextMessage("{\"type\":\"auth\",\"token\":\"token\"}"));
    verify(channel).close();
  }
}
