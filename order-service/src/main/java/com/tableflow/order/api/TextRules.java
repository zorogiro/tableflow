package com.tableflow.order.api;

/** Patterns for text typed by people. Control characters have no place in it. */
final class TextRules {

  /** One line: no control characters. */
  static final String LINE = "[^\\p{Cc}]*";

  /** Free text: line breaks and tabs are fine. */
  static final String TEXT = "[^\\p{Cc}]*+(?:[\\r\\n\\t][^\\p{Cc}]*+)*+";

  private TextRules() {}
}
