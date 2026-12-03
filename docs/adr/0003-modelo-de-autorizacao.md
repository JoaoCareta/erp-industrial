# 0003: modelo de autorização

Data: 02/12/2026. Situação: aceita.

## Contexto

A fábrica começou com concessões por ação (`effective_action`), na fábrica inteira ou num setor. Depois vieram equipes, regras pessoais, campos protegidos (`<módulo>.data.<campo>`) e, na V57, perfis de acesso. As contas antigas não podiam perder alcance na troca.

## Decisão

A autoridade de uma conta numa fábrica é `access.domain.Authority`, e a resposta a "o que esta ação alcança" é um `access.api.RecordScope` (fábrica inteira ou alguns setores, mais a permissão por campo).

- **Administrador** alcança tudo. Só ele alcança chaves `admin.*`.
- **Conta legada** (sem `user_policy`, `managed = false`): valem as ações antigas, na fábrica inteira ou no setor, e todos os campos da ação concedida. As regras são materializadas na primeira edição (`editableRules`).
- **Conta gerenciada** decide cada chave nesta ordem (`Authority.base`):
  1. regra pessoal do setor;
  2. regra pessoal da unidade inteira;
  3. sem regra pessoal: vale se a chave está no perfil da unidade (`unitWide`) ou, para aquele setor, nas equipes ou no perfil setorial (`inherited`).
  Uma regra pessoal `deny` vence o perfil e as equipes. Qualquer chave do módulo exige também `<módulo>.open` no mesmo setor.
- **Perfil de acesso** (`access_profile`, `ProfileScope`): `unit` alimenta `unitWide`; `sectors` alimenta `inherited` com os setores das equipes da pessoa.
- **Porta publicada:** os outros contextos usam `access.api.Authorizer` com cinco operações: exigir a ação (`require`), ler o escopo (`scope`, `unitScope`, `availableScope`) e saber se a conta é gerenciada (`managed`). Ela não foi dividida em portas de decisão e de escopo: as cinco respondem à mesma pergunta sobre a mesma `Authority`, os consumidores que filtram por setor usam as duas metades, e duas interfaces só somariam um parâmetro a esses construtores.
- **Chaves tipadas:** o código cita permissões pelo enum `access.api.Permission`, ações do histórico por `AuditAction`, operações da administração por `Capability` e campos protegidos da produção por `ProtectedField`. Banco e tela continuam com texto; `PermissionCatalog.canonical` e `legacy` traduzem os nomes antigos, e chave desconhecida vale como negada. O front tipa as ações anunciadas pelo `WorkAction` do `docs/openapi.json`, que o `PermissionKeysTest` confere contra o catálogo.
- **Projeção:** um handler marcado com `@ScopedProjection` recebe o `RecordScope` e projeta linhas e campos. Os demais handlers de `/api/units/{plant}/...` passam pelo `UnitProjectionGuard`, que para conta gerenciada exige a fábrica inteira e todos os campos do módulo, exige administrador em `user-administration` e `operational-access`, e nega um segmento de rota desconhecido.

## Consequências

- Uma rota nova sem `@ScopedProjection` não vaza registros de outros setores para contas gerenciadas: ela é negada até alguém decidir a projeção.
- Um segmento de rota novo precisa entrar no `when` do `UnitProjectionGuard`; contas legadas passam pelo guard nesse caso e dependem só do `@RequiresAction`.
- O alcance efetivo exige ler quatro fontes (regras, perfil, equipes, legado). A tela de administração mostra o resumo por `Authority.summary()`.
- Uma chave digitada errado não compila no back nem passa no `typecheck` do front.
- Testes: `AuthorityTest`, `AccessDecisionsTest`, `UnitProjectionGuardTest`, `UnitFieldProjectionTest`, `UserAdministrationTest`, `PermissionKeysTest`.
