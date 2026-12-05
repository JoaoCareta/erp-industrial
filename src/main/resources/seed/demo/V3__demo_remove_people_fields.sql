-- C3 (decisão de 04/12/2026): os perfis de demonstração deixam de guardar *.data.people de Planejamento, Terceiros e
-- Compras, que saiu do catálogo. A migração de plataforma roda antes do seed V1, por isso a limpeza se repete aqui.
delete from access_profile_right where permission_key in ('planning.data.people', 'outsourcing.data.people', 'purchases.data.people');