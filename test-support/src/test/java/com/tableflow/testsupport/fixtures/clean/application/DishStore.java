package com.tableflow.testsupport.fixtures.clean.application;

import com.tableflow.testsupport.fixtures.clean.domain.Dish;

/** Architecture rule fixture. */
public interface DishStore {
  void save(Dish dish);
}
