package com.tableflow.payment.application;

import com.tableflow.payment.domain.Money;
import java.util.Objects;
import java.util.Optional;

/** News about a charge, from the card processor, whose origin has been verified. */
public sealed interface ProviderNotification {

  /** The longest identifier that is stored. */
  int LONGEST_ID = 255;

  /** The processor's identifier of this news: the same when it is delivered again. */
  String eventId();

  /** The processor's identifier of the charge. */
  String intentId();

  /** What the charge says it pays, if it says it in a usable way. */
  Optional<PaymentClaim> claim();

  Money amount();

  /**
   * @param amount what was received
   */
  record Succeeded(String eventId, String intentId, Optional<PaymentClaim> claim, Money amount)
      implements ProviderNotification {

    public Succeeded {
      requireComplete(eventId, intentId, claim, amount);
    }
  }

  /**
   * @param amount what the charge asked for
   */
  record Cancelled(String eventId, String intentId, Optional<PaymentClaim> claim, Money amount)
      implements ProviderNotification {

    public Cancelled {
      requireComplete(eventId, intentId, claim, amount);
    }
  }

  /**
   * One attempt to pay was refused; the charge can still be paid.
   *
   * @param amount what the charge asks for
   */
  record Declined(String eventId, String intentId, Optional<PaymentClaim> claim, Money amount)
      implements ProviderNotification {

    public Declined {
      requireComplete(eventId, intentId, claim, amount);
    }
  }

  private static void requireComplete(
      String eventId, String intentId, Optional<PaymentClaim> claim, Money amount) {
    requireId(eventId, "event");
    requireId(intentId, "intent");
    Objects.requireNonNull(claim, "claim");
    Objects.requireNonNull(amount, "amount");
  }

  /** The value is not repeated: it is whatever the sender put there. */
  private static void requireId(String id, String of) {
    if (id == null || id.isBlank() || id.length() > LONGEST_ID) {
      throw new IllegalArgumentException("An " + of + " identifier is missing or too long");
    }
  }
}
