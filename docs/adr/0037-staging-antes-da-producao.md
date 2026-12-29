# 0037: todo merge passa pelo staging antes da produção

Data: 29/12/2026. Situação: aceita.

## Contexto

O merge na `master` levava a versão direto para a fila de aprovação da produção. A única conferência entre a CI e a fábrica era a própria produção. O usuário criou `staging.mundoeduk.lufan.com.br`, na mesma hospedagem, e pediu que toda versão aprovada em PR vá primeiro para lá, com testes no navegador, e só siga para a produção com a autorização dele.

## Decisão

- **Uma execução, dois ambientes.** O `verify.yml` ganha o job **Deploy staging** (environment `staging`, sem aprovação) entre a identificação do merge e o **Deploy ERP** (environment `production`, com aprovação). Não há branch de staging: a `master` continua a única fonte.
- **O mesmo pacote.** O staging monta o `release.tar.gz`; a produção baixa esse arquivo pelo ID e só o publica com o nome dela. O servidor de cada ambiente aceita apenas o nome do seu pacote (`Site.package`).
- **A produção confere o staging.** Depois da aprovação, o job compara o recibo público do staging com a prova do pacote aprovado. Se outro merge já o substituiu, o job falha: aprova-se a execução mais recente, que contém as duas mudanças.
- **Um quadro com os dois ambientes.** Endereço, portas, pastas e nome do pacote ficam em `SITES` (`scripts/deploy_release.py`), e a variável `ERP_SITE` escolhe. Sem ela é a produção, como nas unidades já instaladas.
- **Nada compartilhado além da máquina.** O staging tem API, Keycloak, bancos, contas de banco e chave do recibo próprios. As contas dele não têm acesso aos bancos da produção.
- **Dados reais ficam no servidor.** O staging recebe uma cópia dos dados do cliente. O repositório é público: nenhum print, rastro ou resposta do staging vai para os artefatos do Actions. O job só confere prontidão, emissor e arquivos públicos; a validação com login acontece fora dele.

## Alternativas

- **Branch `staging`.** Exigiria manter duas linhas em dia e um segundo merge para promover, que poderia levar um conteúdo diferente do testado.
- **Outro workflow, disparado à mão para a produção.** Perderia a ligação entre a aprovação e a execução verificada, que hoje o GitHub registra.
- **Compartilhar o Keycloak ou as contas de banco.** Menos instalação, mas um erro de configuração no staging alcançaria os logins ou os dados da fábrica.

## Consequências

- Com o staging fora do ar, nada chega à produção pelo Actions. O deploy manual do [deploy.md](../deploy.md) continua valendo para uma emergência.
- Duas execuções à espera de aprovação: só a que está no staging pode ser aprovada; a anterior se cancela.
- Uma reexecução só da produção reaproveita o pacote e a prova do staging.
- `SiteTest` prova que os dois ambientes não repetem nenhum valor. `PullReleaseTest` prova que a produção recusa o pacote do staging, espera por ele e recebe o mesmo arquivo. `PublicReleaseTest` prova que só o recibo esperado confirma.

## Justificativa na documentação

- [Actions: ambientes](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments): um job que cita um environment só começa depois das regras dele, e os segredos do environment só chegam aos jobs que o citam. Por isso o staging não tem revisor, e a chave do recibo dele não aparece no job da produção, que recebe a prova já calculada.
- [Actions: reexecução](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs): os jobs que ficam fora da reexecução conservam as saídas da tentativa anterior. É o que permite repetir só a produção com o ID e a prova do staging.
- [download-artifact](https://github.com/actions/download-artifact/blob/v8/README.md): `artifact-ids` baixa um artefato pelo ID, que é único, com o conteúdo direto na pasta indicada. O nome mudaria com o número da tentativa.
- [Apache: mod_rewrite](https://httpd.apache.org/docs/2.4/mod/mod_rewrite.html#rewriteoptions): as regras da pasta de cima só valem na de baixo com `RewriteOptions Inherit`. A pasta do staging fica dentro da pública da produção, e as regras dela substituem as de lá.
