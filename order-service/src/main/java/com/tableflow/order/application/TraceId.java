package com.tableflow.order.application;

/** The identifier of the current request, as it appears in errors and logs. */
public final class TraceId {

  /** Request attribute holding it, set before anything else handles the request. */
  public static final String REQUEST_ATTRIBUTE = "tableflow.traceId";

  private TraceId() {}
}
