# 0034: Keycloak 26.8, tema v2 e retorno fixo

Data: 28/12/2026. Situação: aceita.

## Contexto

O projeto subia o Keycloak 26.6.1. Versões anteriores à 26.7.2 (ou 26.6.6 e 26.4.15, nas linhas delas) têm uma falha em "Esqueceu sua senha?" que troca a senha de outra pessoa sem o link do e-mail. Atualizar mexe em mais três pontos: a Admin API passa a exigir um escopo próprio da conta de serviço, o tema `estacao` partia do tema de login antigo (`keycloak`), e os endereços de retorno do `erp-web` terminavam em `/*`.

## Decisão

- **Versão.** `compose.yaml` usa a 26.8.4, presa por digest.
- **Trava no configurador.** `configure_directory.py --smtp-file` lê a versão do servidor antes de gravar qualquer coisa e para se ela não tiver a correção (`require_reset_link_fix`). Versão que o servidor não mostra conta como sem correção.
- **Escopo da Admin API.** Os dois realms do repositório (`infra/realm.json` e `infra/realm-template.json`) dão `kc-admin-api` ao `erp-directory`. O configurador acrescenta o que faltar num realm existente (`ensure_admin_scope`) e não faz nada num servidor que ainda não tem o escopo.
- **Tema.** `estacao` parte do `keycloak.v2`, só com CSS e imagens: nenhum modelo de página copiado. É sempre escuro, qualquer que seja o tema do sistema. O botão principal é amarelo em todas as telas, também em "Enviar" e "Sair", que eram azuis.
- **Retorno.** Os realms novos aceitam só `https://endereço/`, no login e no "Sair". A tela que volta sempre para a raiz está no [0033](0033-o-login-volta-sempre-para-a-raiz.md) e precisa estar no ar antes de o realm existente mudar.
- **Servidores que já existem.** O roteiro, com a cópia do banco e a volta, está em [deploy.md](../deploy.md#atualizar-o-keycloak).

## Alternativas

- Ficar na linha 26.6 e subir só a correção: a imagem pública dessa linha para na 26.6.4, anterior à correção.
- Copiar os modelos de página do Keycloak para o tema: mais controle do desenho, e cada atualização pediria comparar os modelos à mão.

## Consequências

- A volta para a versão anterior só existe com a cópia do banco feita antes da troca.
- Link direto para uma tela depende de a interface guardar a rota, porque o Keycloak recusa qualquer outro endereço de volta.
- Uma atualização do Keycloak que mude a marcação do login pode desalinhar o CSS do tema; a conferência visual faz parte do roteiro.
- Testes que protegem a decisão: `scripts/test_configure_directory.py` (versão sem a correção, versão desconhecida e escopo) e `scripts/test_tenants.py` (retorno exato e escopo no realm novo).

## Justificativa na documentação

- [Keycloak: CVE-2026-18963](https://github.com/keycloak/keycloak/security/advisories/GHSA-6qm4-x97f-55fh): um atacante sem login força a troca de senha de outra conta sem o link do e-mail; corrigido na 26.7.2, na 26.6.6 e na 26.4.15. São os números que o configurador confere.
- [Keycloak: guia de atualização](https://www.keycloak.org/docs/latest/upgrading/index.html): desde a 26.8.2, o cliente próprio que usa a Admin API precisa do escopo `kc-admin-api`, senão recebe 401. O guia recomenda não usar curinga no endereço de retorno e avisa que o banco atualizado não serve à versão anterior: a volta é a instalação antiga com a cópia do banco.
- [Keycloak: temas](https://www.keycloak.org/ui-customization/themes): para facilitar a atualização, o tema próprio deve estender um dos que vêm com o servidor, com a folha de estilo dele por último. É o que `estacao` faz, sem copiar modelos.
- [Keycloak: endereços de retorno](https://www.keycloak.org/docs/latest/server_admin/index.html#unspecific-redirect-uris_server_administration_guide): registre o endereço mais específico possível, porque um vago permite a um cliente malicioso se passar por outro.
- [RFC 9700, seção 2.1](https://www.rfc-editor.org/rfc/rfc9700.html): o servidor de autorização deve comparar o endereço de retorno por igualdade exata.
