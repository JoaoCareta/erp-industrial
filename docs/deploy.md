# Publicação da Mundo Eduk

O site usa SSH na porta 55, Apache para a interface, uma API Java e Keycloak. Os bancos PostgreSQL da instalação anterior se chamam `erp` e `identity`. A transferência para MariaDB se aplica a `erp`. O Keycloak continua usando `identity` e o emissor `https://mundoeduk.lufan.com.br/auth/realms/industrial`. [Mundo Eduk](https://mundoeduk.lufan.com.br/)

## Primeiro deploy com MariaDB

1. Após a aprovação do PR da migração e o merge na branch padrão (`master`), identifique o SHA integrado. Na execução de **Verificação do ERP** desse SHA, confira o resultado dos testes, inclusive os dois ensaios de atualização. Baixe os artefatos `api` e `web` da mesma execução. O tar de `api` contém a distribuição JVM com `bin/` e `lib/`. O artefato `web` contém `index.html` e `assets/`.
2. Na conta de hospedagem, identifique a configuração efetiva da API, a porta do PostgreSQL, o diretório da distribuição carregada, o document root do domínio e o comando que reinicia somente a API. Registre o destino atual da API e guarde uma cópia do frontend para retorno. Provisione um banco MariaDB vazio e um usuário com acesso a esse banco. Confira a versão da hospedagem contra a versão exercitada pela pipeline e ensaie as migrações antes da janela de corte.
3. Interrompa as escritas do ERP e faça um backup final de `erp` com `pg_dump -Fc`. Confira a restauração em uma base separada. Mantenha PostgreSQL, o banco `identity`, o Keycloak e os arquivos de configuração da conta em operação. Na cópia restaurada, aplique a atualização de grupos e unidades se a instalação for anterior a essa divisão. [Procedimento de transferência](migracao-mariadb.md)
4. Prepare o MariaDB vazio executando a distribuição candidata com a URL `jdbc:mariadb://HOST:PORTA/BANCO`, as credenciais do novo banco e `SPRING_FLYWAY_LOCATIONS=classpath:db/migration`. Para essa inicialização, mantenha a API fora do tráfego público e use uma porta local livre. Após o Flyway aplicar V1, V2 e V5, pare a instância de preparação.
5. Instale as dependências de `scripts/migration-requirements.txt` em um ambiente Python 3.10–3.14 com acesso aos dois servidores. Execute `scripts/migrate_database.py` com os hosts, portas, usuários e nomes de banco da instalação. As senhas vêm de `ERP_SOURCE_PASSWORD` e `ERP_TARGET_PASSWORD`. Repita o comando com as escritas ainda suspensas e confira as 12 contagens e hashes. Guarde o relatório junto ao backup.
6. Instale a distribuição aprovada fora do document root. Faça o caminho de bibliotecas usado pelo lançador Java apontar, por link simbólico, para a `lib/` dessa distribuição. Preserve o alvo anterior para recuperação. Atualize a configuração **da API** com as credenciais MariaDB e o perfil Flyway principal. Reinicie a API e publique a interface preservando `.htaccess` e o encaminhamento de `/api/` e `/auth/`. Valide a prontidão, o login, a equipe e uma ficha publicada antes de reabrir as escritas. O retorno após a primeira nova escrita exige reconciliação dos registros posteriores ao corte.

Inclua o MariaDB no backup diário e confira uma restauração. O backup anterior do PostgreSQL continua necessário para o banco de identidade.

## Deploys seguintes pelo GitHub Actions

O job **Deploy ERP** recebe os mesmos artefatos usados pela verificação do SHA integrado. A execução de `push` na `master` aguarda **Verificação final** e confirma pela API do GitHub qual PR introduziu o commit antes de acessar o ambiente `production`. Os deploys usam uma fila compartilhada. Uma execução antiga que termine depois de uma publicação mais recente não deve substituir a versão em uso. [Workflow](../.github/workflows/verify.yml)

O servidor consulta o workflow por HTTPS com um token fine-grained limitado a este repositório e à permissão Actions de leitura. Guarde-o em `~/.config/erp-industrial/actions-token` com modo 600 e renove-o antes do vencimento. Instale `scripts/pull_release.py` e `scripts/deploy_release.py` em `~/.local/lib/erp-industrial/`. Copie as unidades `infra/erp-pull-release.{service,timer}` para `~/.config/systemd/user/`, execute `systemctl --user daemon-reload` e `systemctl --user enable --now erp-pull-release.timer`.

Na conta SSH, instale `~/.config/erp-industrial/deploy.json` com os caminhos absolutos identificados no primeiro deploy. `api_lib` é o link de bibliotecas que a API em execução usa. `web_root` é o diretório do domínio que contém o `index.html`. `restart_api` contém o executável e seus argumentos para reiniciar somente a API com a configuração da hospedagem. Se o serviço usa o lançador do Gradle, o comando de reinício deve resolver o alvo de `api_lib` e executar o `../bin/erp-industrial` da mesma distribuição. Assim, a lista de JARs acompanha a versão publicada. O formato abaixo usa marcadores que devem ser substituídos pelos valores reais.

```json
{
  "api_lib": "/CAMINHO/DA/API/lib",
  "web_root": "/DOCUMENT_ROOT/DO/DOMINIO",
  "restart_api": ["/CAMINHO/DO/CONTROLE-DA-API", "restart"]
}
```

O servidor confere o SHA-256 do arquivo baixado, ativa a distribuição e publica em `/erp-release.json` só uma prova HMAC-SHA256 do SHA, da execução, da tentativa e do ID do artefato. O site não expõe a versão. O job, com a mesma chave no segredo `ERP_RELEASE_PROOF_KEY` do ambiente **production**, calcula a prova esperada e a compara e verifica a API, o emissor e os arquivos públicos da interface. A conta precisa de Python 3 no servidor, de acesso de escrita às distribuições e ao document root, e de permissão para reiniciar a própria API. Confira o resultado em **Actions → Verificação do ERP → Deploy ERP** e no histórico do ambiente **production**. [Prontidão da API](https://mundoeduk.lufan.com.br/api/ready) · [Emissor OIDC](https://mundoeduk.lufan.com.br/auth/realms/industrial/.well-known/openid-configuration)

Se alguma verificação pública falhar, o instalador restaura a API e o índice anterior da interface. As migrações SQL já aplicadas continuam no MariaDB. Antes de integrar uma alteração de esquema, verifique no ensaio que a versão anterior da API ainda consegue usar o esquema atualizado.

### Contas do banco e trilha de auditoria

A API usa duas contas do MariaDB. As consultas e gravações do dia a dia usam `DB_USER`, que só lê e escreve dados. O Flyway usa `DB_MIGRATE_USER` na inicialização para alterar o esquema e os gatilhos. Sem `DB_MIGRATE_USER`, o Flyway usa a conta da API, como antes. No painel do CWP, o dono da hospedagem cria a conta de dados e libera só `SELECT`, `INSERT`, `UPDATE`, `DELETE`, `CREATE TEMPORARY TABLES`, `LOCK TABLES` e `EXECUTE` no banco do ERP. Depois, grava no `api.env` `DB_USER` e `DB_PASSWORD` da conta nova, e `DB_MIGRATE_USER` e `DB_MIGRATE_PASSWORD` da conta atual. As senhas nunca passam pelo chat nem pelo repositório. A API e o deploy rodam na mesma conta Unix, então quem executar código dentro da API ainda lê o `api.env`. A separação impede que uma injeção de SQL apague a auditoria ou derrube os gatilhos.

A partir da V62, os lançamentos de estoque, os apontamentos, as conferências, as remessas e as vendas só aceitam inclusão. Um gatilho recusa `DELETE` e as alterações fora das colunas de estado previstas (expedição, cancelamento, resolução). A correção é sempre por estorno. `access_audit` também só aceita inclusão; a única mudança permitida é somar uma negativa repetida na mesma linha, dentro de 1 minuto. Ao excluir uma conta, uma equipe ou um perfil, a API grava antes uma cópia da ficha em `removed_record`, que também só aceita inclusão. Uma correção feita à mão no banco precisa remover e recriar o gatilho com a conta de migrações, e fica fora do histórico da aplicação.

Cada registro da auditoria também sai no log `erp.audit` da API, uma linha por evento com a correlação, a ação e o resultado; o conteúdo completo fica na tabela, e nenhum texto vindo do pedido vai para o log. O envio desse log para fora do servidor usa o armazenamento externo do backup (P6) e entra junto com ele.

O administrador vê o histórico em **Pessoas e acessos → Histórico de acessos**: quem fez, o quê, quando, de qual IP e o resultado, só da fábrica dele e dos acessos sem fábrica do próprio grupo, 50 por página. Atrás do Cloudflare, o IP registrado é o da borda até o Apache repassar o IP do visitante (`mod_remoteip`), junto com os ajustes do Cloudflare.

### Instalações que já executaram V19 ou V43 durante o piloto

A V19 inicializa `effective_quantity` nas conferências que ainda têm esse campo nulo. A V43 inicializa `shipped` nas vendas legadas com expedição zero. Logo após a criação das colunas, os registros preexistentes atendem a esses critérios. A quantidade inicial gravada é a mesma dos scripts publicados no commit `7367749`. O novo texto altera dois checksums validados pelo Flyway.

| Versão | Checksum do piloto | Checksum corrigido |
| --- | ---: | ---: |
| V19 | `-33288567` | `2005329121` |
| V43 | `1393876311` | `1759403579` |

Antes da primeira ativação dessa distribuição sobre um MariaDB do piloto, confira o banco selecionado e consulte os registros com a API parada. Guarde a saída com o backup da instalação.

```sql
select database(), installed_rank, version, type, script, checksum, success
from flyway_schema_history where version in ('19','43') order by installed_rank;
```

Para os registros SQL concluídos com o checksum do piloto, execute o arquivo abaixo uma vez na mesma base, pelo cliente MariaDB. Ele altera apenas os checksums que coincidirem com a versão, o nome do script e o valor antigo publicados. Confira a consulta novamente e inicie a API para que o Flyway valide o histórico completo. Uma versão ainda pendente será aplicada pelo Flyway na inicialização. Instalações novas ou já atualizadas seguem o deploy normal. Investigue qualquer valor desconhecido antes de ativar a distribuição. [SQL de compatibilidade](../scripts/upgrade/pilot-checksums.sql) · [Validação do Flyway](https://documentation.red-gate.com/flyway/reference/commands/validate)

Se precisar voltar a um binário que contém os scripts anteriores, com a API parada, use o registro guardado para restabelecer somente os checksums que esse binário espera. Aplique a restituição apenas onde versão, nome do script e checksum atual corresponderem ao par da tabela. Para auditoria, conserve o resultado das consultas e o SHA das duas distribuições.

## Cliente novo e saída de cliente

Cada cliente tem o próprio realm, o próprio endereço e o próprio segredo do diretório. A API aceita só tokens dos realms de clientes ativos (tabela `tenant`), e a tela de login descobre o realm pelo endereço (`/api/tenant`).

**Entrada.** Com uma sessão `kcadm` no realm `master`:

```sh
python3 ~/.local/lib/erp-industrial/onboard_tenant.py --kcadm ~/keycloak/bin/kcadm.sh   --group acme --name "Acme" --plant acme-sp --plant-name "São Paulo" --host acme.exemplo.com.br   --admin-login ana --admin-name "Ana Souza" --admin-email ana@acme.exemplo.com.br
```

O script cria o realm a partir de `realm-template.json` (sem usuários de demonstração, PKCE no `erp-web`, bloqueio por senha errada e política de senha). Também cria o `erp-directory` com segredo gerado no servidor, em `~/.config/erp-industrial/tenants/<grupo>.secret`, o primeiro administrador com senha provisória em `<grupo>.first-login`, e as linhas de grupo, fábrica, cliente e administração no banco. Repetir o comando não duplica nada. O tema de login é o mesmo para todos; o nome do cliente aparece pelo `displayName` do realm. Depois:
- Aponte o DNS.
- Crie o virtual host do Apache com HTTPS, levando `/`, `/api` e `/auth` aos mesmos destinos do endereço atual.
- Na primeira vez, acrescente `ERP_DIRECTORY_SECRETS=~/.config/erp-industrial/tenants` (caminho absoluto) ao `api.env` e reinicie o `erp-api`.
- Entregue a senha provisória em mãos e apague o arquivo. O Keycloak exige a troca no primeiro login.

O cliente começa sem setores e sem perfis prontos; o administrador cria os dois na tela.

**Saída.** `python3 ~/.local/lib/erp-industrial/offboard_tenant.py acme` suspende o cliente. A API recusa os tokens e as contas dele na requisição seguinte, sem reiniciar. O script também exporta as linhas do grupo e das fábricas dele para `~/erp-exports/acme-<data>.sql.gz` (modo 600). `--reactivate` devolve o acesso. Os dados continuam no banco; apagá-los é uma decisão à parte, tomada com o cliente.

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

**"Esqueceu sua senha?" na tela de login.** O link só aparece depois que o realm consegue enviar e-mail. O dono da hospedagem cria uma caixa de envio (por exemplo `nao-responda@` no provedor do domínio) e grava, ele mesmo, um arquivo privado (`chmod 600`) na conta da API, uma chave por linha:

```ini
host=smtp.hostinger.com
port=465
from=nao-responda@lufan.com.br
user=nao-responda@lufan.com.br
password=SENHA-DA-CAIXA
name=ERP Mundo Eduk
```

Depois, rode o configurador com `--smtp-file CAMINHO/DO/ARQUIVO`. Ele grava a caixa no realm e liga o "Esqueceu sua senha?". As mensagens de erro nunca citam o arquivo. O link vai para o e-mail da ficha da pessoa (Administração > Pessoas); quem não tem e-mail continua dependendo de um administrador. A senha de um administrador só pode ser trocada por ele mesmo.

**Segundo fator (OTP) para administradores.** O configurador cria o papel `erp-administrador` e os fluxos `erp-navegador` (login) e `erp-redefinir-senha` ("Esqueceu sua senha?"), e os liga ao realm. Quem tem o papel responde a um código de aplicativo autenticador (Google Authenticator, Microsoft Authenticator, FreeOTP) depois da senha, também ao redefini-la por e-mail. No primeiro login depois de virar administrador, o Keycloak mostra o QR code para cadastrar o aplicativo. Quem não é administrador e cadastrou OTP por conta própria continua respondendo a ele. **Desligado em 03/12/2026, depois de um incidente no cliente:** a API não concede o papel a ninguém, e ninguém o recebe à mão. Sem o papel, os fluxos não pedem código. Quem perder o celular pede ao suporte, que confere a identidade da pessoa e apaga a credencial `otp` dela (`kcadm.sh get users/ID/credentials` e `kcadm.sh delete users/ID/credentials/CREDENCIAL`); no login seguinte, o Keycloak pede um novo cadastro. Se um fluxo com esses nomes já existir com outra estrutura, o configurador para e não o altera. O realm de demonstração (`infra/realm.json`) traz o papel, mas não exige OTP, para os testes de ponta a ponta.

### Conferência antes de ativar uma distribuição

O workflow entrega o pacote `production-directory-v1-<tentativa>`. O publicador anterior busca o nome exato `production-<tentativa>` e ignora o novo pacote. Se o merge ocorrer antes da atualização do publicador, a hospedagem continua com a versão anterior e o job **Deploy ERP** aguarda o recibo por até dez minutos.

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

O publicador e o deploy manual (`deploy_release.py <sha> <execução>`) gravam o recibo depois de ativar a versão. Assim, `/erp-release.json` nunca fica com uma versão antiga. Os dois leem a chave do arquivo indicado em `"release_proof_key"` no `deploy.json`, e recusam ativar sem ela. Gere a chave no servidor e envie-a ao GitHub sem exibi-la:

```sh
umask 077
python3 -c 'import secrets; print(secrets.token_hex(32))' > ~/.config/erp-industrial/release-proof-key
# Na máquina com o gh autenticado:
ssh erp-servidor 'cat ~/.config/erp-industrial/release-proof-key' | gh secret set ERP_RELEASE_PROOF_KEY --env production
```

Acrescente `"release_proof_key": "/home/mundoluf/.config/erp-industrial/release-proof-key"` ao `deploy.json`. Para trocar a chave, repita os dois passos; o próximo deploy usa a nova.

Execute esse verificador e confira seu código de saída. Ele valida a autenticação do cliente e o papel necessário para administrar usuários. O aceite funcional em produção usa uma conta exclusiva de teste. Crie a conta com uma permissão de consulta, edite o nome, recarregue a ficha e confira o novo valor. Revogue a permissão, recarregue a ficha e confira que o módulo também desapareceu da sessão do titular.

Se o job de deploy já tiver expirado, abra a execução de **Verificação do ERP** do mesmo push na `master` e selecione **Re-run failed jobs**. O GitHub gera um pacote com o novo número de tentativa. O publicador atualizado confere o diretório e, após a ativação, registra o SHA, o número da tentativa e o ID desse artefato no recibo.
