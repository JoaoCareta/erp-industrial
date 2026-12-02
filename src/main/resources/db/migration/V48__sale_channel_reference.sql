alter table product_sale
    add column channel_id varchar(120) null,
    add column reference_price decimal(15,2) null check (reference_price >= 0);
