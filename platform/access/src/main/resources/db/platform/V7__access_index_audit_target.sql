-- O nome do setor excluído sai do histórico pelo alvo dele, sem percorrer o histórico da fábrica.
alter table access_audit add key ix_access_audit_target (plant_id, target(191));
