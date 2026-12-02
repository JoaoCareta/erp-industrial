## O que muda

<!-- Uma ou duas frases: o comportamento novo e quem pediu. -->

## Como foi verificado

<!-- Comando, resultado e o que ficou sem rodar. -->

## Checklist

Marque o que se aplica; risque o que não se aplica. Receita completa em [docs/como-criar-feature.md](../docs/como-criar-feature.md).

- [ ] Termo novo ou renomeado está em `docs/glossario.md`.
- [ ] Dependência nova ou atualizada está em `docs/versoes.md`.
- [ ] Rota nova ou alterada está em `docs/openapi.json`, e `frontend/src/shared/api/schema.d.ts` foi regenerado (`npm run api:types`).
- [ ] Regras não óbvias têm KDoc/TSDoc.
- [ ] Decisão de arquitetura tem ADR em `docs/adr/`.
- [ ] Migração nova: versão acrescentada a `TARGET_CORE_VERSIONS` em `scripts/migrate_database.py`.
- [ ] Tabela ou visão nova: registrada no contexto dono em `src/test/kotlin/erp/TableOwnershipTest.kt`.
- [ ] Porta nova em `*.api`: contrato em `src/test/kotlin/erp/PortContractTest.kt`.
- [ ] Comando novo publica o seu fato depois de gravar e não publica na repetição; há teste de integração que o exercita (`FactDiscipline` confere a ordem).
- [ ] Regra nova do domínio tem teste `@Tag("unit")` que falha se ela mudar (piso de mutação, ADR 0007).
- [ ] Classe de dados do domínio nova ou alterada: `src/test/resources/contract/domain-json.txt` regenerado e a diferença revisada.
- [ ] `./scripts/verify.ps1 -Stage Fast` passou.
