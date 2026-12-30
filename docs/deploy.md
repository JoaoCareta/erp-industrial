# Publicação da Mundo Eduk

O site usa SSH na porta 55, Apache para a interface, uma API Java e Keycloak, com o emissor `https://mundoeduk.lufan.com.br/auth/realms/industrial`. O ERP e o Keycloak gravam em MariaDB, cada um no seu banco ([tabela dos ambientes](#staging)). Os bancos PostgreSQL da instalação anterior, `erp` e `identity`, não são mais usados. [Mundo Eduk](https://mundoeduk.lufan.com.br/)

## Primeiro deploy com MariaDB

A transferência do PostgreSQL para o MariaDB foi feita em 26/11/2026 e está registrada em [migracao-mariadb.md](migracao-mariadb.md). Uma instalação nova aplica as baselines de `db/platform` e `db/erp` na primeira subida da API, com a conta de migração.

## Deploys seguintes pelo GitHub Actions

Cada merge vai primeiro para o [staging](#staging) e só segue para a produção com a aprovação ([ADR 0037](adr/0037-staging-antes-da-producao.md)). O job **Deploy ERP** recebe o mesmo pacote que o staging testou, montado com os artefatos da verificação do SHA integrado. A execução de `push` na `master` aguarda **Verificação final** e confirma pela API do GitHub qual PR introduziu o commit antes de acessar o ambiente `production`. Os deploys usam uma fila compartilhada. Uma execução antiga que termine depois de uma publicação mais recente não deve substituir a versão em uso. [Workflow](../.github/workflows/verify.yml)

O servidor consulta o workflow por HTTPS com um token fine-grained limitado a este repositório e à permissão Actions de leitura. Guarde-o em `~/.config/erp-industrial/actions-token` com modo 600 e renove-o antes do vencimento. Instale `scripts/pull_release.py` e `scripts/deploy_release.py` em `~/.local/lib/erp-industrial/`; o deploy não troca essas cópias, e cada mudança neles pede nova instalação. A consulta lê as 10 execuções mais recentes do master e confere o estado de cada uma, sem o filtro `status` do GitHub, que em 16/12/2026 deixou de fora um deploy em andamento. Copie as unidades `infra/erp-pull-release.{service,timer}` para `~/.config/systemd/user/`, execute `systemctl --user daemon-reload` e `systemctl --user enable --now erp-pull-release.timer`.

Na conta SSH, instale `~/.config/erp-industrial/deploy.json` com os caminhos absolutos identificados no primeiro deploy. `api_lib` é o link de bibliotecas que a API em execução usa. `restart_api` contém o executável e seus argumentos para reiniciar somente a API com a configuração da hospedagem. Se o serviço usa o lançador do Gradle, o comando de reinício deve resolver o alvo de `api_lib` e executar o `../bin/erp-industrial` da mesma distribuição. Assim, a lista de JARs acompanha a versão publicada. O formato abaixo usa marcadores que devem ser substituídos pelos valores reais. A pasta pública e a chave do recibo não entram nele: são fixas por ambiente em `SITES`, no `deploy_release.py`, e um `web_root` ou `release_proof_key` de uma instalação antiga é ignorado.

```json
{
  "api_lib": "/CAMINHO/DA/API/lib",
  "restart_api": ["/CAMINHO/DO/CONTROLE-DA-API", "restart"]
}
```

O pacote da API é a distribuição do `installDist` (`erp/app/build/distributions/*.tar`): o `bin/erp-industrial` e, em `lib/`, o `erp-industrial.jar`, um `erp-<módulo>.jar` por módulo do Gradle e as bibliotecas de terceiros ([ADR 0012](adr/0012-modulos-por-contexto.md)). O servidor confere o SHA-256 do arquivo baixado, ativa a distribuição e publica em `/erp-release.json` só uma prova HMAC-SHA256 do SHA, da execução, da tentativa e do ID do artefato. O site não expõe a versão. O job, com a mesma chave no segredo `ERP_RELEASE_PROOF_KEY` do ambiente **production**, calcula a prova esperada e a compara e verifica a API, o emissor e os arquivos públicos da interface. A conta precisa de Python 3 no servidor, de acesso de escrita às distribuições e ao document root, e de permissão para reiniciar a própria API. Confira o resultado em **Actions → Verificação do ERP → Deploy ERP** e no histórico do ambiente **production**. [Prontidão da API](https://mundoeduk.lufan.com.br/api/ready) · [Emissor OIDC](https://mundoeduk.lufan.com.br/auth/realms/industrial/.well-known/openid-configuration)

Se alguma verificação pública falhar, o instalador restaura a API e o índice anterior da interface. As migrações SQL já aplicadas continuam no MariaDB. Antes de integrar uma alteração de esquema, verifique no ensaio que a versão anterior da API ainda consegue usar o esquema atualizado.

### Staging

[staging.mundoeduk.lufan.com.br](https://staging.mundoeduk.lufan.com.br/) fica na mesma hospedagem, com tudo separado da produção:

| | Produção | Staging |
|---|---|---|
| Pasta pública | `~/public_html` | `~/public_html/staging` |
| API | `erp-api`, porta 38080 | `erp-api-staging`, porta 38180 |
| Keycloak | `erp-keycloak`, porta 38081 | `erp-keycloak-staging`, porta 38181 |
| Bancos | ERP e `mundoluf_kcprod` | `mundoluf_stg` e `mundoluf_kcstg` |
| Configuração | `~/.config/erp-industrial` e `~/erp-runtime/config` | `~/.config/erp-industrial-staging` |
| Versões ativadas | `~/.local/share/erp-industrial` | `~/.local/share/erp-industrial-staging` |
| Pacote no Actions | `production-directory-v1-<tentativa>` | `staging-directory-v1-<tentativa>` |

**Do merge à produção.**

1. O merge termina a verificação, e o job **Deploy staging** publica a versão sozinho. Ele confere a prontidão, o emissor e os arquivos públicos.
2. A validação acontece no endereço do staging, com login e dados de lá. Prints e respostas ficam fora do GitHub, porque o repositório é público e os dados são os do cliente. O [teste das telas](../frontend/staging/screens.spec.ts) entra como `teste.staging`, abre cada tela do menu e falha com resposta de erro, erro no console ou aviso na tela, sem gravar nada. Em `frontend/`, a senha sai do servidor direto para a variável, sem aparecer:

   ```powershell
   $env:ERP_STAGING_PASSWORD = ssh erp-mundoeduk 'cat ~/.config/erp-industrial-staging/test-login'
   npm run staging
   ```

3. O dono aprova o **Deploy ERP** na mesma execução. O job confirma que o staging ainda tem aquela versão e entrega o mesmo pacote à produção.

Se houver mais de uma execução esperando, aprove só a mais recente e cancele as outras: a anterior falha, porque o staging já tem a versão seguinte. Se o **Deploy staging** falhar, a produção não é oferecida; corrija e use **Re-run failed jobs**. Para uma emergência com o staging fora do ar, resta o deploy manual (`deploy_release.py <sha> <execução>`).

**Instalação.** Os arquivos do servidor estão em [`infra/staging`](../infra/staging): o `.htaccess` da pasta pública e as unidades do systemd, instaladas em `~/.config/systemd/user/`. Os scripts são os mesmos da produção, numa cópia própria em `~/.local/lib/erp-industrial-staging/`, para uma mudança neles ser testada antes de ir para `~/.local/lib/erp-industrial/`; a variável `ERP_SITE=staging` da unidade escolhe endereço, portas e pastas. `actions-token` é um link para o da produção, renovado num lugar só. A chave do recibo é própria e fica no segredo `ERP_RELEASE_PROOF_KEY` do ambiente **staging**. O cliente do diretório se configura com `python3 configure_directory.py --kcadm CAMINHO --server http://127.0.0.1:38181/auth`, que grava na pasta do staging.

O limite de threads (`nproc`) vale para a conta inteira, produção e staging somados, e os serviços ficam com o que valia quando o gerenciador da conta iniciou. Mudar o limite no CWP não basta. Para aplicá-lo sem root, pela própria conta, com a fábrica parada: `loginctl disable-linger`, encerre todas as sessões SSH, espere a produção sair do ar e entre de novo com `loginctl enable-linger`. Os serviços voltam sozinhos; em 29/12/2026 levou 27 segundos no total e o limite passou de 100 para 1.024. Confira em `Max processes` de `/proc/<PID>/limits`.

**Dados.** `~/.local/lib/erp-industrial-staging/copy-data.sh` refaz o banco do ERP do staging com uma cópia do da produção, que só é lida. Tudo o que foi lançado no staging se perde. A cópia troca o emissor do login em todos os registros e confere a contagem de cada tabela. O endereço do Financeiro não vem da produção: cada cliente fica com o que já tinha no staging, ou sem nenhum ([ADR 0038](adr/0038-financeiro-separado-ligado-pelo-menu.md)). Ele volta no fim, com a API pronta. Ela precisa da mesma versão do ERP nos dois lados, ou de uma mais nova no staging, que migra a cópia ao iniciar.

**Se a cópia falhar.** Não inicie o `erp-api-staging` à mão: o banco pode estar pela metade. Pelo mesmo motivo, não faça merge nem deploy no staging até a cópia terminar, porque o deploy também o inicia. Corrija a causa e rode o `copy-data.sh` de novo, que recomeça do zero. Enquanto a cópia não termina, o endereço do Financeiro do staging fica guardado em `~/.config/erp-industrial-staging/finance-url.sql`, e é dele que a nova tentativa o devolve. Não apague o arquivo, e só troque o endereço depois de uma cópia terminada: o guardado prevalece sobre o do banco. O script o apaga sozinho no fim.

**Logins.** As senhas da produção não vão para o staging. `python3 staging_login.py <login>`, na mesma pasta, pede uma senha que só vale ali e libera a pessoa, que mantém o acesso da conta copiada. O login dos testes automáticos é `teste.staging`: repita `python3 staging_login.py teste.staging --test-admin` (a senha sai de `~/.config/erp-industrial-staging/test-login`) depois de cada cópia, porque a conta dele não existe na produção.

O nginx da hospedagem entrega direto os arquivos estáticos que existem, sem passar pelo `.htaccess`. Por isso `mundoeduk.lufan.com.br/staging/index.html` abre a página, mas `/staging/`, `/staging/api` e `/staging/auth` respondem 404.

### Contas do banco e trilha de auditoria

A API usa duas contas do MariaDB. As consultas e gravações do dia a dia usam `DB_USER`, que só lê e escreve dados. O Flyway usa `DB_MIGRATE_USER` na inicialização para alterar o esquema e os gatilhos. Sem `DB_MIGRATE_USER`, o Flyway usa a conta da API, como antes. No painel do CWP, o dono da hospedagem cria a conta de dados e libera só `SELECT`, `INSERT`, `UPDATE`, `DELETE`, `CREATE TEMPORARY TABLES`, `LOCK TABLES` e `EXECUTE` no banco do ERP. Depois, grava no `api.env` `DB_USER` e `DB_PASSWORD` da conta nova, e `DB_MIGRATE_USER` e `DB_MIGRATE_PASSWORD` da conta atual. As senhas nunca passam pelo chat nem pelo repositório. A API e o deploy rodam na mesma conta Unix, então quem executar código dentro da API ainda lê o `api.env`. A separação impede que uma injeção de SQL apague a auditoria ou derrube os gatilhos.

A partir da V62, os lançamentos de estoque, os apontamentos, as conferências, as remessas e as vendas só aceitam inclusão. Um gatilho recusa `DELETE` e as alterações fora das colunas de estado previstas (expedição, cancelamento, resolução). A correção é sempre por estorno. `access_audit` também só aceita inclusão; a única mudança permitida é somar uma negativa repetida na mesma linha, dentro de 1 minuto. Ao excluir uma conta, uma equipe ou um perfil, a API grava antes uma cópia da ficha em `removed_record`, que também só aceita inclusão. Uma correção feita à mão no banco precisa remover e recriar o gatilho com a conta de migrações, e fica fora do histórico da aplicação.

Cada registro da auditoria também sai no log `erp.audit` da API, uma linha por evento com a correlação, a ação e o resultado; o conteúdo completo fica na tabela, e nenhum texto vindo do pedido vai para o log. O envio desse log para fora do servidor usa o armazenamento externo do backup (P6) e entra junto com ele.

O administrador vê o histórico em **Pessoas e acessos → Histórico de acessos**: quem fez, o quê, quando, de qual IP e o resultado, só da fábrica dele e dos acessos sem fábrica do próprio grupo, 50 por página. Atrás do Cloudflare, o IP registrado é o da borda até o Apache repassar o IP do visitante (`mod_remoteip`), junto com os ajustes do Cloudflare.

### Backup diário

Todo dia às 3h15 o servidor copia o banco do ERP e o banco do login da produção para `~/erp-runtime/backup`, em `erp-<data>.sql.gz` e `login-<data>.sql.gz`, e guarda 30 dias. Os arquivos estão em [`infra/backup`](../infra/backup): `backup.sh` vai para `~/.local/lib/erp-industrial/` com modo 700, e as unidades `erp-backup`, para `~/.config/systemd/user/`. O staging não tem backup: os dados dele são refeitos com `copy-data.sh`.

- **O banco sai da configuração dos serviços** (`DB_URL` e `KC_DB_URL`): trocar de banco não pede mudança no backup.
- **A cópia do ERP usa a conta de migração.** A conta do dia a dia não tem o privilégio `TRIGGER`, e o `mariadb-dump` para no primeiro gatilho. Foi o que deixou a produção sem backup de 04/12 a 29/12/2026.
- **Uma cópia só vale se terminou.** Se uma falha, a outra roda assim mesmo, as anteriores ficam e o serviço termina em `failed`. O motivo fica em `ultimo-erro.log`, na mesma pasta; vazio quer dizer que a última deu certo.

Para rodar na hora: `systemctl --user start erp-backup.service`. Para saber se está em dia: `ls -l ~/erp-runtime/backup`.

**Restauração.** Crie um banco vazio com `character set utf8mb4 collate utf8mb4_uca1400_ai_ci` e carregue com `zcat erp-<data>.sql.gz | mariadb --binary-mode <banco>`. Os gatilhos e as visões pertencem à conta de migração (`DEFINER`), que precisa existir no servidor de destino. Compare a contagem das tabelas antes de apontar a API para ele. A cópia de 29/12/2026 foi restaurada num MariaDB 11.8.10 descartável: 72 tabelas do ERP e 90 do login com as mesmas contagens da produção, 28 visões sem erro e os 64 gatilhos ativos. Depois da carga, [confira o físico contra o razão](#conferir-o-físico-dos-materiais).

As cópias ficam no mesmo servidor que o banco. Elas cobrem erro de operação e migração ruim, mas não a perda do servidor.

### Migração que falhou no servidor

O MariaDB confirma cada `alter table` e `create table` na hora em que os executa, e nenhum rollback os desfaz ([commit implícito](https://mariadb.com/docs/server/reference/sql-statements/transactions/sql-statements-that-cause-an-implicit-commit)). Por isso, uma migração que para no meio deixa no banco o que veio antes da linha com erro, e o Flyway a marca como falha no histórico do módulo. A versão nova não sobe, e o instalador devolve a anterior, que funciona com a falha registrada, desde que os comandos já aplicados sejam compatíveis com ela (regra M5 do [ADR 0011](adr/0011-migracoes-por-modulo.md)). Entregar de novo não adianta: o Flyway recusa o módulo até a falha ser retirada. O caminho é o do [Flyway](https://documentation.red-gate.com/flyway/reference/usage/frequently-asked-questions): desfazer à mão, `repair`, corrigir e entregar.

1. Cancele a execução do **Deploy ERP** no GitHub. Enquanto ela está em andamento, `pull_release.py` tenta de novo a cada 30 s.
2. Faça uma cópia do banco do ERP antes de mexer nele.
3. No log da API, anote o arquivo e a linha do erro (`Location` e `Line`). O módulo é a pasta do arquivo: `db/platform` usa a tabela `flyway_history_platform`, `db/erp` usa `flyway_history_erp`, e a demonstração, `flyway_history_demo`. Confira a falha: `select version, description, success from flyway_history_erp where success = 0;`
4. Abra o arquivo e confira, com `show create table`, o que os comandos anteriores à linha do erro já criaram ou mudaram. Desfaça do último para o primeiro, com a conta de migração. Um `update` ou `delete` seguido de um comando de esquema também ficou gravado; se não houver como desfazê-lo com segurança, restaure a cópia anterior à entrega.
5. Rode o [`repair`](https://documentation.red-gate.com/flyway/reference/commands/repair) só no histórico desse módulo. Ele tira a linha da falha e não limpa o que a migração deixou no banco, daí o passo 4 vir antes. Use a versão do Flyway do [catálogo](versoes.md) e, em `MIGRACOES`, as mesmas pastas da versão que está no ar, para o `repair` não mudar mais nada no histórico. A senha vai na variável `FLYWAY_PASSWORD`, nunca no comando.

   ```sh
   flyway -url="jdbc:mariadb://ENDERECO:3306/BANCO" -user=CONTA_DE_MIGRACAO -table=flyway_history_erp -locations=filesystem:MIGRACOES/db/erp,filesystem:MIGRACOES/db/callback repair
   ```

   Depois, `info` com os mesmos parâmetros não mostra mais a falha.
6. Corrija a causa. Se foi um dado do servidor, corrija o dado e repita a entrega. Se foi o SQL, mude o próprio arquivo: ele nunca terminou no servidor, e uma migração nova viria depois dele e não seria alcançada. O banco de teste em que a versão antiga do arquivo passou precisa ser recriado, porque o checksum muda.
7. Ensaie numa cópia dos dados do servidor e faça a nova entrega. `/api/ready` só responde pronto quando o histórico de todos os módulos termina sem falha.

### Conferir o físico dos materiais

O físico de cada material fica gravado na conta, somado por um gatilho a cada lançamento ([ADR 0046](adr/0046-saldo-de-material-gravado-na-conta.md)). Rode a consulta no banco do ERP depois da entrega que leva a migração `V8` (no staging antes de aprovar a produção, e na produção em seguida), depois de restaurar uma cópia e depois de carregar um arquivo de saída de cliente. Ela só lê, e tem de voltar vazia:

```sql
select a.plant_id, a.material_id, a.physical from stock_account a
where a.physical <> (select coalesce(sum(m.quantity), 0) from stock_movement m
                     where m.plant_id = a.plant_id and m.material_id = a.material_id);
```

Cada linha é uma conta cujo saldo não bate com os lançamentos. O razão é que vale: descubra o que gravou a diferença antes de corrigir a conta.

### Conferir a sobra das entradas do intermediário

O que as baixas usaram de cada entrada fica gravado nela, por gatilho ([ADR 0052](adr/0052-sobra-de-cada-entrada-do-intermediario-gravada.md)). Rode a consulta nas mesmas ocasiões da anterior, a partir da entrega que leva a migração `V10`. Ela só lê, e tem de voltar vazia:

```sql
select r.plant_id, r.movement_id, r.consumed from internal_receipt r
where r.consumed <> (select coalesce(sum(c.quantity), 0) from internal_consumption c
                     where c.plant_id = r.plant_id and c.receipt_movement = r.movement_id and not exists (
                         select 1 from stock_movement x where x.plant_id = r.plant_id
                             and x.material_id = r.material_id and x.source_id = c.consumption_movement));
```

Cada linha é uma entrada cuja sobra não bate com as baixas. As baixas é que valem.

A `V10` recusa uma entrada com mais baixas que o aceito, e pararia no meio. Antes de publicar a versão que a leva, no staging e na produção, rode esta no banco do ERP. Ela só lê, e tem de voltar vazia:

```sql
select r.plant_id, r.movement_id, r.accepted, sum(c.quantity) as used from internal_receipt r
join internal_consumption c on c.plant_id = r.plant_id and c.receipt_movement = r.movement_id
where not exists (select 1 from stock_movement x where x.plant_id = r.plant_id
                      and x.material_id = r.material_id and x.source_id = c.consumption_movement)
group by r.plant_id, r.movement_id, r.accepted
having used > r.accepted;
```

Se vier alguma linha, não publique: descubra de onde ela veio antes de corrigi-la.

### Conferir as OS encerradas antes de publicar

A API recusa montar uma OS encerrada que nunca foi liberada, também ao ler do banco: com uma linha assim, a tela que a incluísse responderia erro 500. Nenhum comando nem migração grava essa linha, porque encerrar sempre exigiu a OS liberada, mas o banco não a impede. Antes de publicar a versão que traz essa recusa, no staging e na produção, e depois de carregar dados de fora, rode a contagem no banco do ERP. Ela só lê, e tem de dar zero:

```sql
select count(*) from production_order where closed_at is not null and released_at is null;
```

Se não der, não publique: descubra de onde a linha veio antes de corrigi-la.

### Versão anterior de volta depois da `V7` do ERP

Quando a entrega falha, ou quando a versão anterior é posta de volta, ela roda sobre o banco já migrado. As telas e os saldos continuam certos. Só uma coisa muda para quem usa: na OS que a versão nova já encerrou, corrigir a conferência (recontagem) ou lançar volta ou reposição do terceiro responde erro 500. Nada é gravado, nem pela metade. Não repita a operação nem mexa no banco: espere a versão nova voltar e refaça o lançamento nela. As OS abertas, e as encerradas pela versão anterior, seguem sem mudança. [ADR 0045](adr/0045-pecas-das-os-encerradas-num-total-gravado.md)

## Corte das migrações (ADR 0011 e 0036)

A release que refaz as baselines não sobe sobre o banco em uso: o Flyway acusa o checksum da `V1` e a API nova recusa o banco antigo, como a antiga recusa o novo. O corte é feito na máquina local, sobre uma réplica da produção, e chega ao servidor por restauração num banco novo. O banco atual fica intacto e é o caminho de volta. Os dados do cliente ficam só em `.erp-local/` (fora do git); os relatórios em `.erp-local/replica/ensaio/` têm só contagens e hashes. [ADR 0011](adr/0011-migracoes-por-modulo.md) · [ADR 0036](adr/0036-reset-das-migracoes.md) · [Ferramenta](../scripts/cutover.ps1)

**O que não muda.** O corte só troca o banco do ERP. O Keycloak de produção (realm, tema da tela de login, usuários e senhas) não é tocado: o deploy troca a `lib` da API e a interface e reinicia só a API. Ninguém refaz login com senha provisória nem troca senha; a tabela `account` vai para o banco novo com o mesmo emissor e o mesmo sujeito de cada pessoa (CHECKSUM conferido no passo 6). A senha provisória e o tema "Estação de turno" são só do Keycloak local (`infra/realm.json`), que nunca é importado em produção.

**Antes da janela.**

1. No CWP, o dono da hospedagem cria um banco novo vazio e concede tudo nele à conta de migração (`DB_MIGRATE_USER`); à conta de dados (`DB_USER`), só os privilégios da seção anterior. Por SSH, `show grants` das duas contas confere.
2. `./scripts/cutover.ps1 -Step Replica` sobe a réplica local (MariaDB 11.8.10, a mesma collation, `sql_mode` e fuso da hospedagem) e o Python do corte. Um ensaio completo (`Pull`, `Level`, `Cut`, `Reads`) sem parar a API mostra que tudo bate antes do dia.
3. Merge do PR com a verificação verde. O job **Deploy ERP** fica esperando a aprovação do ambiente `production`; nenhum outro merge até o fim da janela.

**Durante a janela.**

| Passo | Ação | Conferência |
|---|---|---|
| 1 | `systemctl --user stop erp-api` (o Keycloak continua) | `/api/ready` deixa de responder |
| 2 | `cutover.ps1 -Step Pull`: dump do banco em uso para `producao` na réplica | contagem e `CHECKSUM TABLE … EXTENDED` iguais, tabela a tabela |
| 3 | `cutover.ps1 -Step Level -From <revisão anterior ao reset>`: leva `producao` à última versão antes do reset, quando a produção está atrás dela | os dois históricos do Flyway terminam sem falha |
| 4 | `cutover.ps1 -Step Cut`: `corte` com as baselines até as visões, `scripts/cutover.py`, gatilhos | `database_compare.py`: 0 diferença de esquema e de dados entre `producao` e `corte` |
| 5 | `cutover.ps1 -Step Reads`: esta revisão sobe no `corte` | `RecentUpgradeTest`: históricos em dia, contagens da produção, leitura de cada unidade |
| 6 | `cutover.ps1 -Step Ship -NewDatabase <banco novo>`: dump do `corte` sem `DEFINER`, restauração no banco novo (recusa se não estiver vazio) | contagem e `CHECKSUM` do banco novo iguais aos do `corte` |
| 7 | Backup do `api.env` (`api.env.bak-<data>`); `DB_URL` aponta para o banco novo | `diff` com o backup mostra só essa linha |
| 8 | O dono aprova o **Deploy ERP**. O servidor puxa o pacote, troca a `lib` e reinicia a API; o Flyway só valida | o job confere a prova, a prontidão e o emissor |
| 9 | Login real com a conta e a senha de sempre (sem troca de senha), extratos, OS, vendas e saldos | `/api/ready/detail` conta as migrações dos dois históricos; QA em `docs/qa/` |
| 10 | Reabrir para o cliente | a partir daqui a volta deixa de ser trivial |

**Volta atrás.** Até o passo 7: devolver o `DB_URL`, se já trocado, e `systemctl --user start erp-api`; a release antiga sobe no banco antigo. Se o passo 8 falhar, o `deploy_release.py` devolve a `lib` antiga, que recusa o banco novo: cancelar a execução do Deploy ERP no GitHub (o `pull_release.py` tenta de novo a cada 30 s enquanto ela está em andamento), devolver o `DB_URL` e reiniciar a API. A nova tentativa usa **Re-run failed jobs**. Depois do passo 10, as escritas novas existem só no banco novo: a correção é para frente.

**Depois.** Validada a produção, o dono confirma e o banco antigo é apagado, com a réplica local e os dumps em `.erp-local/replica/` (ADR 0036). A exclusão não tem volta: a correção passa a ser para a frente.

## Cliente novo e saída de cliente

Cada cliente tem o próprio realm, o próprio endereço e o próprio segredo do diretório. A API aceita só tokens dos realms de clientes ativos (tabela `tenant`), e a tela de login descobre o realm pelo endereço (`/api/tenant`).

**Entrada.** Com uma sessão `kcadm` no realm `master`:

```sh
python3 ~/.local/lib/erp-industrial/onboard_tenant.py --kcadm ~/keycloak/bin/kcadm.sh   --group acme --name "Acme" --plant acme-sp --plant-name "São Paulo" --host acme.exemplo.com.br   --admin-login ana --admin-name "Ana Souza" --admin-email ana@acme.exemplo.com.br
```

O login e o nome do primeiro administrador seguem os limites da ficha de usuário: login de 3 a 64 letras minúsculas sem acento, números, ponto, hífen ou sublinhado; nome de até 128 caracteres. Fora deles, o script para antes de criar qualquer coisa.

O script cria o realm a partir de `realm-template.json` (sem usuários de demonstração, PKCE no `erp-web`, bloqueio por senha errada e política de senha). Também cria o `erp-directory` com segredo gerado no servidor, em `~/.config/erp-industrial/tenants/<grupo>.secret`, o primeiro administrador com senha provisória em `<grupo>.first-login`, e as linhas de grupo, fábrica, cliente e administração no banco. Repetir o comando não duplica nada. O tema de login é o mesmo para todos; o nome do cliente aparece pelo `displayName` do realm. Depois:
- Aponte o DNS.
- Crie o virtual host do Apache com HTTPS, levando `/`, `/api` e `/auth` aos mesmos destinos do endereço atual.
- Na primeira vez, acrescente `ERP_DIRECTORY_SECRETS=~/.config/erp-industrial/tenants` (caminho absoluto) ao `api.env` e reinicie o `erp-api`.
- Entregue a senha provisória em mãos e apague o arquivo. O Keycloak exige a troca no primeiro login.

O cliente começa sem setores e sem perfis prontos; o administrador cria os dois na tela.

**Financeiro no menu.** O item só aparece no cliente que tem o endereço do Financeiro gravado, e só para o administrador e para quem recebeu a permissão "Abrir o Financeiro" ([ADR 0038](adr/0038-financeiro-separado-ligado-pelo-menu.md)). No cliente novo, acrescente `--finance-url https://financeiro.acme.exemplo.com.br` ao comando da entrada. No que já existe, repetir a entrada com o endereço para com erro, sem mudar nada; grave-o no banco do ERP daquele ambiente, depois que o Financeiro estiver no ar nele:

```sql
update tenant set finance_url='https://financeiro.acme.exemplo.com.br' where group_id='acme';
```

Se o cliente também tem staging, instale antes o `copy-data.sh` deste repositório no servidor, com modo 700: o deploy não troca essa cópia, e a anterior levaria o endereço da produção ao staging.

O banco recusa o que não começa por `https://`. As telas abertas recebem o item na próxima leitura do contexto, em até 10 segundos; `finance_url=null` o tira do mesmo jeito.

**Saída.** `python3 ~/.local/lib/erp-industrial/offboard_tenant.py acme` suspende o cliente. A API recusa os tokens e as contas dele na requisição seguinte, sem reiniciar. O script também exporta as linhas do grupo e das fábricas dele para `~/erp-exports/acme-<data>.sql.gz` (modo 600). A carga dele noutro banco tem passo a passo próprio, logo abaixo. `--reactivate` devolve o acesso. Os dados continuam no banco; apagá-los é uma decisão à parte, tomada com o cliente.

**Carregar o arquivo de saída.** Ele só se carrega num banco **sem gatilhos**, como a carga do corte: esquema, carga, gatilhos. Os totais já vêm somados no arquivo (o físico dos materiais, o usado de cada entrada do intermediário, os movimentos de peças e as peças das OS encerradas), e com os gatilhos seriam somados de novo; as OS e as remessas ganhariam número novo, e parte da história seria recusada. A primeira instrução do arquivo confere isso e recusa o banco que tenha gatilhos, sem gravar nada. Use a conta de migração, que enxerga os gatilhos, e nunca `--force`, que passaria por cima da recusa.

1. Crie um banco vazio com `character set utf8mb4 collate utf8mb4_uca1400_ai_ci` e aplique nele as migrações **da mesma versão que gerou o arquivo**, a de `/erp-release.json`, a partir do código dela: `ERP_CUTOVER=triggers`, com `DB_URL` no banco novo, em `./gradlew :erp:app:test --rerun --tests erp.CutoverTest` (com as credenciais do banco, `OIDC_ISSUER` e `OIDC_JWKS`, sem as quais ele para com aviso), o passo do [corte](#corte-das-migrações-adr-0011-e-0036) que completa as baselines. O `ERP_CUTOVER=schema` não serve aqui: ele para na `V2`, e as tabelas do arquivo têm as colunas das migrações seguintes.
2. Anote a contagem de `information_schema.triggers`, guarde os gatilhos num arquivo, retire-os do banco, carregue os dados e crie os gatilhos de novo. Rode com `set -e`: se `gatilhos.sql` sair vazio, nada pode ser retirado:

   ```sh
   mariadb-dump --no-data --no-create-info --triggers BANCO > gatilhos.sql
   grep -qi trigger gatilhos.sql
   mariadb -N -e "select concat('drop trigger \`', trigger_name, '\`;') from information_schema.triggers where trigger_schema = database()" BANCO | mariadb BANCO
   zcat acme-<data>.sql.gz | mariadb --binary-mode BANCO
   mariadb BANCO < gatilhos.sql
   ```

3. Confira que a contagem de `information_schema.triggers` voltou a ser a de antes e [confira o físico](#conferir-o-físico-dos-materiais). Os papéis (`job_role` e `role_action`) são da instalação, não do cliente, e não vão no arquivo: se ela tem papéis próprios, crie-os também aqui. Se a carga parar no meio, apague o banco e recomece: carregar de novo por cima repete linhas.

## Registro de validação em 26/11/2026

`python -m unittest discover -s scripts -p 'test_*release.py' -v` passou nos 16 testes de identificação do PR, preparação e envio do pacote, ativação e recuperação com falhas simuladas. `python scripts/catalog.py` validou os 37 componentes do catálogo. No Windows, `./scripts/setup.ps1` e `./scripts/verify.ps1 -Base ca9d9a4` encontraram acesso negado ao Docker Desktop. O próximo teste é executar a verificação completa no GitHub Actions e conferir os artefatos da migração. A ativação por SSH depende dos caminhos e do comando de reinício confirmados na hospedagem.

## Cadastro de usuários pelo ERP

A API usa um cliente confidencial do mesmo realm do login. Configure `ERP_DIRECTORY_BASE` com a base interna confiável do Keycloak (incluindo `/auth`, quando aplicável), `ERP_DIRECTORY_CLIENT` com o ID do cliente e `ERP_DIRECTORY_SECRET` com o segredo do ambiente. Use HTTPS fora da rede privada do Compose. Habilite as credenciais de cliente e atribua à conta de serviço o papel `realm-management/manage-users`. Permita a edição de login no realm e declare o atributo `erpAccountId` com leitura e escrita exclusivas de administradores do diretório. A API usa a marca para retomar a mesma criação após uma interrupção. [Keycloak Admin REST API](https://www.keycloak.org/docs-api/latest/rest-api/index.html)

O titular troca a senha temporária no primeiro login. No ambiente real, a vinculação inicial de administradores usa o emissor e o sujeito verificados no diretório. O nome de login por si só não concede privilégios. A carga sintética cadastra `joao.otavio` e `eder.araujo` apenas na unidade de demonstração. Para um realm local novo, `scripts/up.ps1` gera as credenciais de desenvolvimento e guarda a senha inicial na pasta local ignorada pelo Git, em `.erp-local/demo-first-login`. O import do Keycloak só cria realms novos. Volumes existentes requerem configuração do cliente e do atributo no próprio realm.

## Ativar o cadastro em um realm que já existe

O import de `infra/realm.json` configura instalações novas. Uma publicação do ERP sobre a instalação existente troca os artefatos da aplicação. O cliente confidencial usado pela API precisa existir no realm `industrial` da hospedagem. O cliente `erp-web` atende ao login no navegador. É possível entrar e consultar Permissões mesmo quando a criação de usuários e a edição de uma identidade estão indisponíveis.

Em 01/12/2026, a página de autorização de produção respondeu `Client not found` para `erp-directory` após a publicação de `4123320`. Quando o Keycloak recusa a atualização de uma identidade, a transação também desfaz as alterações locais da mesma ficha. Uma edição exclusivamente de permissões usa o banco do ERP.

### Configuração pelo responsável pela hospedagem

1. Na conta que executa a API, autentique a CLI administrativa do Keycloak com um operador autorizado a configurar o realm. Na hospedagem, o Keycloak atende em `http://127.0.0.1:38081/auth`. Por exemplo, `kcadm.sh config credentials --server http://127.0.0.1:38081/auth --realm master --user NOME_DO_OPERADOR` solicita a senha de forma interativa. Para um administrador local do realm, use `--realm industrial`. [CLI administrativa do Keycloak](https://www.keycloak.org/docs/latest/server_admin/index.html#admin-cli)
2. Execute `python3 scripts/configure_directory.py --kcadm /CAMINHO/keycloak/bin/kcadm.sh` a partir da cópia aprovada. Ele usa a sessão da CLI, configura o cliente de serviço e grava suas variáveis em `~/.config/erp-industrial/directory.env`, um arquivo privado. Uma segunda execução reutiliza o cliente e o segredo. Cada execução também confere o bloqueio após 5 senhas erradas (de 1 a 15 minutos) e a política de senha com 12 ou mais caracteres, diferente do login e das 3 últimas, exige HTTPS fora da rede local (`sslRequired=external`) e grava no realm o que faltar. O titular nunca troca o próprio login; só o administrador. Se o realm antigo bloquear a edição de login, o configurador informa o impedimento. O responsável pelo realm pode acrescentar `--enable-admin-login-edit` para habilitar a edição administrativa e conservar o bloqueio de alteração pelo próprio titular. O instalador pede revisão do responsável quando a mudança também afetaria autocadastro ou provedores externos. As exigências de e-mail e sobrenome são preservadas. Quando obrigatórios, o Keycloak solicita esses dados ao titular no primeiro acesso.
3. Acrescente o arquivo privado ao serviço `erp-api.service` com a diretiva abaixo em um *drop-in*. Confira que o lançador da API recebe os mesmos valores. Em seguida, execute `systemctl --user daemon-reload` e `systemctl --user restart erp-api.service`.

```ini
[Service]
EnvironmentFile=%h/.config/erp-industrial/directory.env
```

**"Esqueceu sua senha?" na tela de login.** O link só aparece depois que o realm consegue enviar e-mail. O dono da hospedagem cria uma caixa de envio (por exemplo `nao-responda@` no provedor do domínio) e grava, ele mesmo, o arquivo privado `~/.config/erp-industrial/smtp.env` (`chmod 600`) na conta da API, uma chave por linha:

```ini
host=smtp.hostinger.com
port=465
from=nao-responda@lufan.com.br
user=nao-responda@lufan.com.br
password=SENHA-DA-CAIXA
name=ERP Mundo Eduk
```

Depois, rode o configurador com `--smtp`. Ele grava a caixa no realm e liga o "Esqueceu sua senha?". Ele para sem gravar nada se a versão do servidor não tiver a correção descrita em [Atualizar o Keycloak](#atualizar-o-keycloak); a sessão da CLI precisa ser do realm `master`, o único que mostra a versão. As mensagens de erro nunca citam o arquivo. O link vai para o e-mail da ficha da pessoa (Administração > Pessoas); quem não tem e-mail continua dependendo de um administrador. A senha de um administrador só pode ser trocada por ele mesmo: se ele a perder, recupera pelo e-mail, com a recuperação ligada, ou com quem opera o login, que [põe uma provisória](#senha-provisória-de-um-administrador).

**Segundo fator (OTP) para administradores.** O configurador cria o papel `erp-administrador` e os fluxos `erp-navegador` (login) e `erp-redefinir-senha` ("Esqueceu sua senha?"), e os liga ao realm. Quem tem o papel responde a um código de aplicativo autenticador (Google Authenticator, Microsoft Authenticator, FreeOTP) depois da senha, também ao redefini-la por e-mail. No primeiro login depois de virar administrador, o Keycloak mostra o QR code para cadastrar o aplicativo. Quem não é administrador e cadastrou OTP por conta própria continua respondendo a ele. **Desligado em 03/12/2026, depois de um incidente no cliente:** a API não concede o papel a ninguém, e ninguém o recebe à mão. Sem o papel, os fluxos não pedem código. Quem perder o celular pede ao suporte, que confere a identidade da pessoa e apaga a credencial `otp` dela (`kcadm.sh get users/ID/credentials` e `kcadm.sh delete users/ID/credentials/CREDENCIAL`); no login seguinte, o Keycloak pede um novo cadastro. Se um fluxo com esses nomes já existir com outra estrutura, o configurador para e não o altera. O realm de demonstração (`infra/realm.json`) traz o papel, mas não exige OTP, para os testes de ponta a ponta.

### Senha provisória de um administrador

Quem opera o login, com a [CLI administrativa](https://www.keycloak.org/docs/latest/server_admin/index.html#admin-cli) autenticada no realm do cliente ou no `master`, confere a identidade da pessoa e roda, com o realm e o login dela:

```sh
kcadm.sh set-password -r REALM --username LOGIN --temporary
```

Sem `--new-password` e sem a variável `KC_CLI_PASSWORD`, a CLI pede a senha no terminal, sem mostrá-la, e ela não entra na linha de comando. A pessoa troca a provisória no primeiro acesso.

### Atualizar o Keycloak

A versão do projeto está em `compose.yaml`. Antes de atualizar um servidor, leia no [guia de atualização](https://www.keycloak.org/docs/latest/upgrading/index.html) as mudanças entre a versão dele e a nova. O banco do login é o do endereço `KC_DB_URL`, no arquivo de configuração do serviço do Keycloak: `mundoluf_kcprod` na produção e `mundoluf_kcstg` no staging. Confira ali antes de copiar. A versão nova altera esse banco na primeira partida, e o Keycloak não desfaz essa mudança: a única volta é a instalação anterior com a cópia do banco.

**Enquanto a versão for menor que 26.7.2** (ou 26.6.6 e 26.4.15, nas linhas delas), deixe "Esqueceu sua senha?" desligado em todos os realms. Nessas versões, um defeito permite trocar a senha de outra pessoa sem o link do e-mail ([CVE-2026-18963](https://github.com/keycloak/keycloak/security/advisories/GHSA-6qm4-x97f-55fh)). O configurador recusa `--smtp-file` nelas. Quem esquecer a senha pede uma provisória ao administrador; o administrador que perder a própria a recupera com quem opera o login ([como](#senha-provisória-de-um-administrador)), porque outro administrador não a redefine.

Os comandos abaixo usam uma sessão `kcadm` no realm `master`. `REALM` é cada realm de cliente, um por vez.

```sh
K=/CAMINHO/keycloak/bin/kcadm.sh
$K update realms/REALM -s resetPasswordAllowed=false
```

**Troca.**

1. Ensaie numa cópia do banco do login, com a versão nova: login, troca de senha e cadastro de um usuário pelo ERP.
2. Baixe a versão nova do site do Keycloak e extraia-a numa pasta ao lado da atual. Copie `conf/` (menos `cache-ispn.xml`), `providers/` e `themes/` da instalação atual.
3. Troque a pasta `themes/estacao` pela de `infra/themes/estacao` desta revisão. O tema parte do `keycloak.v2`, que já existe na 26.6, e por isso também pode ser instalado antes da troca de versão.
4. Pare o Keycloak e só então copie o banco do login, com o mesmo `mariadb-dump` do [backup diário](../infra/backup/backup.sh). Confira que o arquivo termina com `Dump completed` e guarde a cópia fora da pasta da instalação. Com ele parado, ninguém entra, e quem está dentro sai quando o token vence.
5. Aponte o serviço para a instalação nova e inicie. A mudança do banco roda sozinha na partida; acompanhe o log até o fim.
6. Dê o escopo `kc-admin-api` aos clientes de diretório de cada realm: o `erp-directory` e, onde houver o Financeiro, o `financeiro-directory`. Desde a 26.8.2, a Admin API responde 401 à conta de serviço que não o tem, e o cadastro de pessoas, no ERP e no Financeiro, para até este passo. O login não depende dele. O comando pula o cliente que o realm não tem.

   ```sh
   ESCOPO=$($K get client-scopes -r REALM --fields id,name --format csv --noquotes | grep ',kc-admin-api$' | cut -d, -f1)
   for NOME in erp-directory financeiro-directory; do
     CLIENTE=$($K get clients -r REALM -q clientId=$NOME --fields id --format csv --noquotes)
     [ -z "$CLIENTE" ] || $K update clients/$CLIENTE/default-client-scopes/$ESCOPO -r REALM -n -b '{}'
   done
   ```

7. Confira antes de liberar: a versão em `$K get serverinfo --fields 'systemInfo(version)'`; o login, a senha errada e o "Sair" no endereço de cada cliente, com o visual da estação; o código de saída de `check-directory`; a edição do nome de uma conta de teste pelo ERP; e, onde houver o Financeiro, a inclusão nele de uma pessoa que já tem login.
8. Religue "Esqueceu sua senha?" nos realms que têm caixa de envio (`-s resetPasswordAllowed=true`) e faça uma troca completa pelo e-mail com uma conta de teste.

**Endereço de retorno dos realms que já existem.** Os realms novos aceitam só a raiz do endereço ([ADR 0033](adr/0033-o-login-volta-sempre-para-a-raiz.md)). Nos antigos, faça a troca **depois** que a tela que volta sempre para a raiz estiver no ar naquele endereço. A tela anterior volta para a página aberta, e o Keycloak recusaria o login dela.

```sh
WEB=$($K get clients -r REALM -q clientId=erp-web --fields id --format csv --noquotes)
$K update clients/$WEB -r REALM -s 'redirectUris=["https://ENDERECO-DO-CLIENTE/"]'
```

Entre por um link direto de uma tela e use o "Sair". Se a interface precisar voltar a uma versão anterior a essa tela, devolva antes `https://ENDERECO-DO-CLIENTE/*`.

**Volta.** Pare o Keycloak, restaure no banco do login a cópia feita no passo 4, aponte o serviço para a instalação anterior, com o tema dela, e inicie. O que mudou no Keycloak depois da cópia, como senhas trocadas e contas novas, se perde: confira no histórico de acessos do ERP quem foi criado nesse intervalo. Volte a deixar "Esqueceu sua senha?" desligado, se a versão anterior for menor que as citadas acima.

### Conferência antes de ativar uma distribuição

O workflow entrega à produção o pacote `production-directory-v1-<tentativa>`. O publicador anterior busca o nome exato `production-<tentativa>` e ignora o novo pacote. Se o merge ocorrer antes da atualização do publicador, a hospedagem continua com a versão anterior e o job **Deploy ERP** aguarda o recibo por até dez minutos.

Antes da ativação, instale `deploy_release.py`, `pull_release.py`, `check_directory.py`, `rotate_secrets.py`, `configure_directory.py`, `onboard_tenant.py`, `offboard_tenant.py` e `infra/realm-template.json` em `~/.local/lib/erp-industrial/`. A troca periódica dos segredos está em [rotacao-de-segredos.md](rotacao-de-segredos.md). Salve o executável abaixo como `~/.local/lib/erp-industrial/check-directory`, com permissão de execução para o dono. Acrescente `"directory_check": ["/home/mundoluf/.local/lib/erp-industrial/check-directory"]` a `~/.config/erp-industrial/deploy.json`. O publicador executa a conferência antes da ativação e antes de emitir o recibo `directory_checked` que o GitHub Actions exige. A prontidão da nova versão exige `ready: true` em `/api/ready`, que só fica verdadeiro com as migrações aplicadas e o diretório configurado nas variáveis carregadas na própria JVM. A rota pública não detalha o estado; quem está autenticado vê migrações e diretório em `/api/ready/detail`. O verificador deve receber os mesmos valores carregados pela API.

```sh
#!/bin/sh
set -eu
set -a
. "$HOME/erp-runtime/config/api.env"
. "$HOME/.config/erp-industrial/directory.env"
exec python3 "$HOME/.local/lib/erp-industrial/check_directory.py"
```

### Chave do recibo de versão

O publicador e o deploy manual (`deploy_release.py <sha> <execução>`) gravam o recibo depois de ativar a versão. Assim, `/erp-release.json` nunca fica com uma versão antiga. Os dois leem a chave de `~/.config/erp-industrial/release-proof-key`, e recusam ativar sem ela. Gere a chave no servidor e envie-a ao GitHub sem exibi-la:

```sh
umask 077
python3 -c 'import secrets; print(secrets.token_hex(32))' > ~/.config/erp-industrial/release-proof-key
# Na máquina com o gh autenticado:
ssh erp-servidor 'cat ~/.config/erp-industrial/release-proof-key' | gh secret set ERP_RELEASE_PROOF_KEY --env production
```

Para trocar a chave, repita os dois passos; o próximo deploy usa a nova.

Execute esse verificador e confira seu código de saída. Ele valida a autenticação do cliente e o papel necessário para administrar usuários. O aceite funcional em produção usa uma conta exclusiva de teste. Crie a conta com uma permissão de consulta, edite o nome, recarregue a ficha e confira o novo valor. Revogue a permissão, recarregue a ficha e confira que o módulo também desapareceu da sessão do titular.

Se o job de deploy já tiver expirado, abra a execução de **Verificação do ERP** do mesmo push na `master` e selecione **Re-run failed jobs**. O GitHub gera um pacote com o novo número de tentativa. O publicador atualizado confere o diretório e, após a ativação, registra o SHA, o número da tentativa e o ID desse artefato no recibo.
