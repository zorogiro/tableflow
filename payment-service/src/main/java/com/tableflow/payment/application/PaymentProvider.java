package com.tableflow.payment.application;

/**
 * The card processor. The share ID is the idempotency key of a call, so that repeating it returns
 * the same intent instead of creating a second one, for as long as the processor keeps the key
 * (Stripe: at least 24 hours). It also keeps a failed result. A caller therefore stores the intent
 * it got, never changes the facts of a share, and never replaces a share whose intent may exist
 * without cancelling that intent.
 *
 * <p>Not to be called inside a database transaction.
 */
public interface PaymentProvider {

  /**
   * Prepares the charge of one share, for the customer's device to confirm.
   *
   * @throws PaymentProviderUnavailableException if no usable answer was had: the intent may or may
   *     not exist, so repeat later with the same share ID
   * @throws PaymentProviderConflictException if the share was sent before with other facts: an
   *     intent for it probably exists
   * @throws PaymentProviderRejectedException if this charge is refused, by the processor or because
   *     its currency cannot be sent: no intent was created
   */
  ProviderIntent createIntent(Charge charge);
}
