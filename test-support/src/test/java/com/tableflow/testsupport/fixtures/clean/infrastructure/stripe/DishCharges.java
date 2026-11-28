package com.tableflow.testsupport.fixtures.clean.infrastructure.stripe;

import com.stripe.StripeClient;
import java.net.http.HttpClient;

/** Architecture rule fixture: an adapter may use the clients of other systems. */
public class DishCharges {
  public StripeClient stripe;
  public HttpClient http;
}
