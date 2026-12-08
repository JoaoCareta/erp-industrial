-- Etapas do roteiro: a OS copia da ficha publicada o roteiro do produto inteiro (embalagem, conferência), que vale uma vez
-- por kit. Fica fora de `pieces`; o apontamento dele usa piece_index = quantidade de peças. OS antigas ficam sem roteiro do produto.
alter table production_order add column product_steps longtext character set utf8mb4 collate utf8mb4_bin null
    check (json_valid(product_steps));
