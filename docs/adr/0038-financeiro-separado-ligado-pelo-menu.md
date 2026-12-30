# 0038: o Financeiro é um sistema separado, ligado pelo menu

Data: 29/12/2026. Situação: aceita.

## Contexto

O cliente do ERP também usa o Lufan Financeiro (contas a pagar e a receber, tesouraria, fluxo de caixa e DRE), que tem repositório, banco e publicação próprios. A pessoa precisa passar de um para o outro sem procurar endereço nem digitar a senha de novo. O dono do produto escolheu o caminho em 29/12/2026.

Foram descartados:

- **Trazer o Financeiro para dentro do ERP:** daria um serviço só, mas ele deixaria de poder ser vendido sem o ERP, e os módulos, as migrações e as telas prontas teriam de ser refeitos aqui.
- **Mostrar o Financeiro dentro de uma tela do ERP:** exigiria afrouxar a proteção que impede as páginas de serem abertas dentro de outra (`frame-ancestors 'none'`).

## Decisão

- O ERP só guarda o endereço e mostra o link. O item "Financeiro ↗" fecha o grupo Comercial do menu e abre o Financeiro em **outra aba**; a tela aberta no ERP não muda.
- O endereço é **de cada cliente**: `tenant.finance_url`, preenchido por quem opera a instalação. O banco só aceita `https://`. Sem endereço, o menu fica como sempre foi.
- Só recebe o endereço (`financeUrl`, em `GET /api/me/context`) quem tem a permissão **Abrir o Financeiro** (`finance.open`) na unidade inteira ou administra a unidade. A regra mora em `Authority.financeAddress`, no servidor; a tela só desenha o que recebeu.
- **A permissão libera o link, não o Financeiro.** O que a pessoa vê e faz lá é decidido lá, pelas permissões dele.
- O login é o do realm do cliente, o mesmo nos dois sistemas.

## Consequências

- Cada sistema é publicado, cai e volta sozinho.
- A base comum dos dois é mantida em dois repositórios.
- Compras e vendas do ERP não viram títulos no Financeiro. Essa integração exige um plano próprio.
- Tirar a permissão de alguém some com o item, mas não encerra o acesso dela ao Financeiro: esse se tira lá.
- A cópia dos dados da produção para o staging mantém o endereço do próprio staging, para o menu de lá não levar ao Financeiro de verdade.
- O cliente do diretório do Financeiro mora no realm do ERP, então a atualização do Keycloak cuida dos dois ([deploy](../deploy.md#atualizar-o-keycloak)).
- Protegem a decisão: `AuthorityTest.theFinanceAddressIsOnlyForWhoOpensItInTheWholePlant`, `UnitFieldProjectionTest.theFinanceAddressOnlyReachesWhoOpensItInTheWholeUnit`, `TenantIsolationTest.eachClientReceivesOnlyItsOwnFinanceAddress`, `AccessSchemaTest.theFinanceAddressIsHttpsOrEmpty`, `frontend/tests/finance-link.test.tsx`, `frontend/e2e/access.spec.ts` e `scripts/test_copy_data.py`.

## Justificativa na documentação

A separação é escolha do dono do produto. A documentação sustenta o mecanismo.

- [Keycloak: fluxos de autenticação](https://www.keycloak.org/docs/latest/server_admin/index.html#_authentication-flows): no primeiro login, o Keycloak grava um cookie de sessão; com o cookie presente, o login seguinte é aceito sem executar mais nada. Por isso quem já entrou no ERP não digita a senha no Financeiro, que usa o mesmo realm.
- [MDN: elemento `<a>`](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/a): `target="_blank"` já se comporta como `rel="noopener"`, que fica escrito para os navegadores antigos, e o link que abre outra aba deve avisar. Por isso o item tem a seta à vista e o texto "(abre em nova aba)" para o leitor de tela.
- [MDN: frame-ancestors](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/frame-ancestors): a diretiva diz que páginas podem incorporar esta num quadro, e `'none'` recusa todas. Mostrar um sistema dentro do outro exigiria abrir essa exceção.
- [MariaDB: CONSTRAINT](https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint): a linha que torna falsa a expressão do `CHECK` é recusada. O endereço vira link na tela, então a recusa do que não é `https://` fica no banco, que vale para qualquer caminho de gravação.
