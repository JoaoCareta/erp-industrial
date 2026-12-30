# 0039: toda unidade mantém um administrador, e só ele mesmo larga o papel

Data: 29/12/2026. Situação: aceita.

## Contexto

Só o administrador muda os acessos de uma unidade, e a administração fica toda no ERP. A unidade precisa ter sempre quem administre, e a conta de um administrador precisa ser só dele. O dono do produto aprovou as duas regras em 29/12/2026.

## Decisão

- **Toda unidade mantém um administrador.** A edição que tira o papel e a exclusão da conta são recusadas quando alguma unidade ficaria sem nenhum: "Esta é a única pessoa administradora. Dê o acesso a outra antes". A exclusão confere todas as unidades da conta. Conta removida não conta; conta legada com o papel conta.
- **O papel só sai, numa edição, pela mão do próprio titular:** a recusa diz o que dá para fazer: "Só a própria pessoa larga o papel de administrador. Peça a ela ou exclua a conta dela". Excluir a conta de outro administrador continua possível a quem administra todas as unidades dela.
- **A senha e o e-mail de um administrador, só ele mesmo altera.** O e-mail entra na regra da senha porque é para ele que vai o link de "Esqueceu sua senha?".
- **A contagem é feita com o grupo travado** (`AdministrationGate.lockedGroup`, [0010](0010-toda-acao-e-atomica.md)): dois administradores que saem ao mesmo tempo não contam um com o outro.
- As regras moram no domínio, em `AdministratorRole.kt` e `IdentityChange.requireOwnCredentials`. A tela mostra a recusa junto do campo, com a frase do servidor.

## Consequências

- Uma unidade nunca fica sem quem administre os acessos.
- Para sair, o único administrador dá antes o acesso a outra pessoa.
- Um administrador que não larga o papel só o perde com a exclusão da conta.
- O administrador que perde a senha não a tem redefinida por outro administrador: ele a recupera pelo e-mail, se a recuperação estiver ligada, ou com quem opera o login.
- Protegem a decisão: `AdministratorRoleTest`, `AdministrationRulesTest.onlyTheOwnerChangesAnAdministratorsEmail`, `UserAdministrationTest` (`theLastAdministratorNeverLeaves`, `onlyWhoStillAdministersThePlantCounts`, `everyPlantKeepsAnAdministrator`, `onlyTheHolderDropsTheAdministratorRole`, `onlyTheHolderChangesAnAdministratorsEmail`, `theAdministratorCountAgreesWithEachAccountsAuthority`) e `CommandRacesTest.rivalAdministratorsNeverDropEachOther`.

## Justificativa na documentação

As duas regras são do dono do produto. A documentação sustenta o mecanismo que as cumpre.

- [MariaDB: SELECT ... FOR UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update): a trava dura até a transação confirmar, e as outras transações não travam a mesma linha enquanto isso. Por isso o segundo comando do grupo espera o primeiro terminar.
- [MariaDB: SET TRANSACTION](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/set-commands/set-transaction): em `READ COMMITTED`, cada leitura consistente tem o próprio retrato, mais novo, mesmo dentro da transação. Assim a contagem feita depois da trava vê a saída que o primeiro comando confirmou.
- [Keycloak: Enabling forgot password](https://www.keycloak.org/docs/latest/server_admin/index.html#enabling-forgot-password): a pessoa informa o login ou o e-mail e recebe por e-mail o link para redefinir as credenciais. Por isso o e-mail do administrador segue a mesma regra da senha.
