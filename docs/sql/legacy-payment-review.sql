-- Continue with legacy-payment-review-next.sql using the last row, not an offset.
-- Bind $1 to the review cutoff in the application's local timestamp convention.
-- Choose a cutoff older than the normal request and shutdown windows.
select order_id, request_key, total_amount, currency, review_reason, state_since
from legacy_payment_review_candidates
where state_since < $1
order by state_since, order_id
limit 50;
