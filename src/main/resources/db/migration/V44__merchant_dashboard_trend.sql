-- Range scans for an individual merchant, including days with no approved payments.
create index idx_orders_tenant_dashboard_date on orders (merchant_id, created_at)
    where ownership_mode = 'TENANT';

-- Read model only. Look up the latest attempt before testing its status.
create view merchant_dashboard_order_facts as
select o.merchant_id, o.created_at, o.currency,
       case when latest.status = 'APPROVED' then latest.amount end as approved_amount
from orders o
left join lateral (
    select p.status, p.amount
    from payments p
    where p.ownership_mode = 'TENANT' and p.merchant_id = o.merchant_id and p.order_id = o.id
    order by p.id desc
    limit 1
) latest on true
where o.ownership_mode = 'TENANT';
