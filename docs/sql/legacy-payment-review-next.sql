-- Operator-only continuation of legacy-payment-review.sql. Keep the original cutoff ($1).
-- Bind the last returned state_since ($2, full timestamp precision) and order_id ($3).
-- For a consistent scan, use one short REPEATABLE READ READ ONLY transaction.
-- End the transaction before external reconciliation. These rows never authorize a resend.
select order_id, request_key, total_amount, currency, review_reason, state_since
from legacy_payment_review_candidates
where state_since < $1
  and (state_since, order_id) > ($2, $3)
order by state_since, order_id
limit 50;
