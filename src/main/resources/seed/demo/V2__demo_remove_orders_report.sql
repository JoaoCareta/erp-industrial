-- C2 (decisão de 04/12/2026): os perfis de demonstração deixam de guardar orders.report, que saiu do catálogo. A
-- demonstração roda depois da plataforma, então a limpeza da plataforma (V4__access_remove_orders_report) não a alcança.
delete from access_profile_right where permission_key = 'orders.report';
