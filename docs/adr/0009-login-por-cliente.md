# 0009: login por cliente, um emissor por grupo

Data: 04/12/2026. Situação: aceita.

## Contexto

Até 03/12/2026 a instalação tinha um emissor de login só (`OIDC_ISSUER`, realm `industrial`) e um cliente. Para atender uma segunda empresa sem misturar contas, cada cliente precisa do próprio realm, do próprio endereço e do próprio segredo do diretório, e um cliente suspenso precisa perder o acesso na hora, sem reiniciar a API.

## Decisão

- Cliente é um grupo (`GroupId`) com uma linha em `tenant` (V69): emissor, endereço das chaves, realm, endereço web (`web_host`), cliente do diretório e situação. O nome no código é `tenant`; na tela, "Empresa" (glossário).
- A API aceita só tokens de emissores de clientes ativos (`TrustedIssuers`, implementado por `JdbcTenants`), e uma conta só vale com o emissor do seu grupo.
- A tela pergunta `/api/tenant` (`@PublicRoute`) qual cliente atende o endereço aberto. A escolha é `TenantLogins.resolve` no domínio: endereço conhecido leva ao seu cliente; numa instalação com um cliente só (contando os suspensos), qualquer endereço leva a ele.
- O cliente original (`OwnInstallation`) é o único que lê `OIDC_ISSUER`/`OIDC_JWKS`, `ERP_DIRECTORY_CLIENT` e `ERP_DIRECTORY_SECRET`. Os clientes novos entram por `scripts/onboard_tenant.py`, com o segredo em `ERP_DIRECTORY_SECRETS/<grupo>.secret`.
- O realm `industrial` continua sendo o do cliente original.

## Consequências

- Um segredo vazado alcança um realm só; suspender um cliente é uma atualização de linha.
- `TenantLoginsTest` cobre a escolha do cliente; `TenantIsolationTest` cobre o isolamento entre dois clientes com MariaDB; `PortContractTest` cobre a resposta nula para emissor desconhecido.
- Um segundo cliente exige endereço próprio: sem `web_host`, só a instalação de cliente único o encontra.

## Justificativa na documentação

- [Spring Security: vários emissores](https://docs.spring.io/spring-security/reference/7.0/servlet/oauth2/resource-server/multitenancy.html): um modo de separar clientes é o emissor (`iss`) do token assinado, com o `JwtIssuerAuthenticationManagerResolver`. Para não reiniciar a aplicação a cada cliente novo, a página sugere configurá-lo com um repositório alterável em execução; aqui ele é a tabela `tenant`, lida por `TrustedIssuers`.
