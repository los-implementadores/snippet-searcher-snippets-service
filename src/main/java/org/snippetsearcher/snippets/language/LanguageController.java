package org.snippetsearcher.snippets.language;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/languages")
public class LanguageController {

  private final LanguageRegistry registry;

  public LanguageController(LanguageRegistry registry) {
    this.registry = registry;
  }

  @GetMapping
  public List<SupportedLanguage> supportedLanguages() {
    return registry.supportedLanguages();
  }
}
