package org.snippetsearcher.snippets.snippet;

import org.snippetsearcher.snippets.events.MessageHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Which inbound message types this service understands, and what it does with each. */
@Configuration
class SnippetMessageHandlers {

  @Bean
  MessageHandler<SnippetMessages.LintResult> lintResultHandler(SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.LINT_RESULT, SnippetMessages.LintResult.class, service::applyLint);
  }

  @Bean
  MessageHandler<SnippetMessages.FormatResult> formatResultHandler(SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.FORMAT_RESULT, SnippetMessages.FormatResult.class, service::applyFormat);
  }

  @Bean
  MessageHandler<SnippetMessages.ShareAdded> shareAddedHandler(SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.SHARE_ADDED, SnippetMessages.ShareAdded.class, service::addShare);
  }

  @Bean
  MessageHandler<SnippetMessages.OwnerRulesChanged> relintOwnerHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.RELINT_OWNER,
        SnippetMessages.OwnerRulesChanged.class,
        service::relintOwner);
  }

  @Bean
  MessageHandler<SnippetMessages.OwnerRulesChanged> reformatOwnerHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.REFORMAT_OWNER,
        SnippetMessages.OwnerRulesChanged.class,
        service::reformatOwner);
  }

  @Bean
  MessageHandler<SnippetMessages.LanguageReleased> revalidateLanguageHandler(
      SnippetMessageService service) {
    return MessageHandler.of(
        SnippetMessages.REVALIDATE_LANGUAGE,
        SnippetMessages.LanguageReleased.class,
        service::revalidateLanguage);
  }
}
