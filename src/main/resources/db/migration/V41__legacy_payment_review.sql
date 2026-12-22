-- A candidate is not evidence of a failed provider operation. Never resend from this view.
create index ix_legacy_payment_review_orders on orders (updated_at, id)
    where ownership_mode = 'LEGACY' and status in ('PAYMENT_PENDING', 'FAILED');

create view legacy_payment_review_candidates as
select o.id as order_id, o.updated_at as state_since, o.total_amount, o.currency,
       'ORDER-' || o.id || '-PAYMENT-APPROVE' as request_key,
       case
           when o.status = 'PAYMENT_PENDING' then 'APPROVAL_IN_FLIGHT'
           when p.status = 'CONFIRMATION_REQUIRED' then 'APPROVAL_UNKNOWN'
           else 'CANCELLATION_UNKNOWN'
       end as review_reason
from orders o
left join payments p on p.order_id = o.id and p.ownership_mode = 'LEGACY'
    and p.payment_request_id = 'ORDER-' || o.id || '-PAYMENT-APPROVE'
where o.ownership_mode = 'LEGACY'
  and o.status in ('PAYMENT_PENDING', 'FAILED')
  and (o.status = 'PAYMENT_PENDING' or p.status = 'CONFIRMATION_REQUIRED'
       or (p.status = 'APPROVED' and exists (
            select 1 from audit_logs a where a.order_id = o.id and a.ownership_mode = 'LEGACY'
            and a.action in ('PAYMENT_CANCEL_REQUESTED', 'PAYMENT_CANCEL_REVIEW')
       )));
