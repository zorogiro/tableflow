package com.tableflow.testsupport.fixtures.clean.api;

import com.tableflow.testsupport.fixtures.clean.application.DishStore;
import com.tableflow.testsupport.fixtures.clean.domain.Dish;

/** Architecture rule fixture. */
public class DishController {
  public void create(DishStore store, String name) {
    store.save(new Dish(name));
  }
}
