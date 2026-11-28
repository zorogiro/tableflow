package com.tableflow.payment;

import com.tableflow.testsupport.PostgresTestConfiguration;

/** Gives an application started by hand the test database. */
final class TestDatabase {

  static final String ARGUMENT =
      "--spring.main.sources=" + PostgresTestConfiguration.class.getName();

  private TestDatabase() {}
}
