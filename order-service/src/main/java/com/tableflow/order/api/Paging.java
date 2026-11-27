package com.tableflow.order.api;

/** Limits of every paged list. */
final class Paging {

  static final String DEFAULT_SIZE = "50";
  static final int MAXIMUM_SIZE = 100;

  /** Far beyond any menu; keeps offsets small enough for the database. */
  static final int MAXIMUM_PAGE = 10_000;

  private Paging() {}
}
