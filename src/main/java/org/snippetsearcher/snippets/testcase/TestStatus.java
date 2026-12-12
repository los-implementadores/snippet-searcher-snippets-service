package org.snippetsearcher.snippets.testcase;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Last known outcome of a test, with the words the UI uses ({@code "success" | "fail"}). A test is
 * pending from any change of the snippet or of its tests until the language service answers.
 */
public enum TestStatus {
  @JsonProperty("pending")
  PENDING,
  @JsonProperty("success")
  SUCCESS,
  @JsonProperty("fail")
  FAIL
}
