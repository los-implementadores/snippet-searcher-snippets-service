package org.snippetsearcher.snippets.snippet;

import org.snippetsearcher.snippets.events.MessageHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Which messages from other services this service understands, and what it does with each. */
@Configuration
class SnippetMessageHandlers {

  @Bean
  MessageHandler<SnippetMessages.LintResult> lintFinishedHandler(SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.LINT_FINISHED, SnippetMessages.LintResult.class, service::applyLint);
  }

  @Bean
  MessageHandler<SnippetMessages.FormatResult> formatFinishedHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.FORMAT_FINISHED, SnippetMessages.FormatResult.class, service::applyFormat);
  }

  @Bean
  MessageHandler<SnippetMessages.ShareAdded> accessGrantedHandler(SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.ACCESS_GRANTED, SnippetMessages.ShareAdded.class, service::addShare);
  }

  @Bean
  MessageHandler<SnippetMessages.OwnerRulesChanged> lintRulesChangedHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.LINT_RULES_CHANGED,
        SnippetMessages.OwnerRulesChanged.class,
        service::relintOwner);
  }

  @Bean
  MessageHandler<SnippetMessages.OwnerRulesChanged> formatRulesChangedHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.FORMAT_RULES_CHANGED,
        SnippetMessages.OwnerRulesChanged.class,
        service::reformatOwner);
  }

  @Bean
  MessageHandler<SnippetMessages.LanguageReleased> parserReleasedHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.PARSER_RELEASED,
        SnippetMessages.LanguageReleased.class,
        service::revalidateLanguage);
  }

  @Bean
  MessageHandler<SnippetMessages.ReanalysisRequest> reanalysisRequestedHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.SNIPPET_REANALYSIS_REQUESTED,
        SnippetMessages.ReanalysisRequest.class,
        service::reanalyze);
  }
}
