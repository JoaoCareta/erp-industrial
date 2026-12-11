-- Defeitos do manual (10/12/2026): "Corrigir conferência" mostrava a conferência de kits sem data nem pessoa ("31/12/1969"),
-- porque a leitura das linhas não trazia o que a conferência grava. A visão dá o nome de quem conferiu como as das outras
-- conferências (internal_receipt_author, kit_correction_author), com "(Removido)" para a conta removida.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create view finished_kit_receipt_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor
from finished_kit_receipt r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;
