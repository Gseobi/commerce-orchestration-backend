alter table catalog_skus add column offer_version bigint not null default 0 check (offer_version >= 0);
