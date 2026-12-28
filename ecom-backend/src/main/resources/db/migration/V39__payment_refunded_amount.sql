-- How much of a payment Stripe has already sent back.
--
-- Until now any charge.refunded event, partial or not, marked the whole payment
-- "refunded". Cancelling an order now refunds what is left of the payment, so
-- "what is left" has to be known: a refund made by hand in the Stripe dashboard
-- leaves no row in the refunds table that carries it.
ALTER TABLE payments
    ADD COLUMN refunded_amount NUMERIC(12,2) NOT NULL DEFAULT 0;

-- Refunds the shop issued itself are already on record.
UPDATE payments p
   SET refunded_amount = r.total
  FROM (SELECT payment_intent_id, SUM(amount) AS total
          FROM refunds
         WHERE status = 'SUCCEEDED'
         GROUP BY payment_intent_id) r
 WHERE p.pg_payment_id = r.payment_intent_id;
