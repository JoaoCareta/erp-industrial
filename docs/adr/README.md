# Decisões de arquitetura (ADR)

Cada arquivo registra uma decisão que não é óbvia lendo o código. Uma decisão nova entra no mesmo PR que a aplica; uma decisão revista ganha um ADR novo que cita o anterior, em vez de reescrevê-lo.

| Nº | Decisão |
|---|---|
| [0001](0001-leitura-por-sql-direto.md) | Leituras saem por SQL direto para o tipo de resposta; escritas passam pelo agregado |
| [0002](0002-spi-na-api-do-consumidor.md) | A SPI entre contextos fica na `api` de quem consome |
| [0003](0003-modelo-de-autorizacao.md) | Autorização: conta legada ou gerenciada, escopo por setor, perfis e projeção negada por padrão |
| [0004](0004-publicacao-com-corpo-gravado.md) | A versão publicada é devolvida com o corpo gravado, sem reserializar |
| [0005](0005-identificadores-tipados.md) | `PlantId` e `GroupId` em todas as assinaturas; `String` só na borda |
| [0006](0006-visoes-publicadas.md) | Uma visão do banco lê outro contexto só por visões publicadas |
| [0007](0007-piso-de-mutacao.md) | Piso de 90% de mutação no domínio, com os mutantes equivalentes registrados |
| [0008](0008-dinheiro-com-duas-casas.md) | Dinheiro com duas casas em todo o sistema; só a conta intermediária usa precisão cheia |
| [0009](0009-login-por-cliente.md) | Login por cliente: um emissor, um endereço e um segredo do diretório por grupo |
| [0010](0010-toda-acao-e-atomica.md) | Toda ação é atômica: o comando trava o que decide antes de ler |
| [0011](0011-migracoes-por-modulo.md) | Migrações por módulo, só para frente, com prova de equivalência; o corte das 72 migrações antigas |
| [0012](0012-modulos-por-contexto.md) | Um módulo do Gradle e um pacote do npm por contexto; outro contexto só pelo `-api` |
| [0013](0013-harness-confere-o-comportamento.md) | O harness confere o comportamento: cada item do padrão que dá para reconhecer no código reprova por teste |
| [0014](0014-estoque-de-pecas-no-estoque.md) | O Estoque é dono do saldo e dos lançamentos de peças |
| [0015](0015-composicao-em-camadas-e-custo-calculado.md) | A composição sobe em camadas; a versão do produto congela as fichas das peças; o custo é calculado com o preço do dia, e o preço em uso é o mais recente |
| [0016](0016-campo-digitado-com-duas-casas.md) | Todo campo decimal digitado tem no máximo duas casas, na tela e na API; a conta interna e a versão publicada mantêm a precisão |
| [0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md) | O saldo de peças guarda a etapa e o custo médio, a peça do estoque é reservada sozinha para a OS liberada há mais tempo, e quem tem `stock.write` lança peças |
| [0018](0018-quantidade-da-ficha-com-quatro-casas.md) | A quantidade de matéria-prima digitada nas fichas tem quatro casas (0,0037 GL de tinta por placa); o resto do que se digita segue com duas |
| [0019](0019-validacao-nativa-e-so-apoio-a-frase-e-da-tela.md) | A validação nativa do navegador é só apoio: onde a tela já tem a frase da recusa, ela a mostra, marca o campo e cala a bolha (`quiet`) |
| [0020](0020-versao-publicada-pode-ser-excluida.md) | A versão publicada pode ser excluída: some das listas e o número não volta; a usada por OS fica guardada para ela, a sem OS sai do banco |
| [0021](0021-produtividade-e-manutencao.md) | A produtividade do setor é o tempo da ficha das peças boas sobre as horas das equipes menos a máquina parada; o horário fica na equipe, com vigência, e a manutenção só se desfaz por estorno |
| [0022](0022-tempo-por-ciclo-e-rendimento-do-insumo.md) | O Tempo da etapa vale "a cada N peças" e o insumo aceita rendimento, por ciclo inteiro na peça ("1 PL rende 237 peças, sai de 2 em 2") e pela fração exata no subproduto ("1 GL rende 270 placas"); os campos do setor fazem a conta do corte a laser |
| [0023](0023-corte-a-laser-deixa-de-ser-regra-do-sistema.md) | O corte a laser deixa de ser regra do sistema: sai o bloco fixo, a ficha antiga é lida pelos campos do cliente e o corpo gravado não muda |
| [0024](0024-produtividade-por-funcionario.md) | A produtividade de cada pessoa soma os apontamentos da conta dela, com o setor da etapa; ver nomes é permissão própria e não há porcentagem por pessoa |
| [0025](0025-fato-sem-consumidor-fica-na-aplicacao.md) | O fato que só o próprio contexto publica e nenhum outro consome fica na `application`; vai para o `-api` quando outro contexto passar a escutá-lo |
| [0026](0026-inicio-e-fim-da-tarefa.md) | O operador inicia a etapa no Kanban e o apontamento grava os minutos, só no horário da equipe do setor; quem esqueceu informa o tempo, só o administrador corrige e a eficiência da pessoa é o tempo da ficha sobre o medido |
| [0027](0027-subproduto-de-subproduto.md) | O subproduto leva outro subproduto, sem limite de níveis: só o ciclo é recusado, o custo soma todos os níveis e cada nível tem a OS dele |
| [0028](0028-kit-de-produtos.md) | O kit de produtos é um produto marcado (`bundle`), montado por OS com produtos do estoque de acabados: a separação os tira do disponível, a conferência do físico, e o custo soma a última ficha de cada um |
| [0029](0029-tendencia-da-quinzena.md) | A quinzena sugere compra, produção e montagem pela tendência da venda dos últimos 15 dias, descida pelas fichas do kit à matéria-prima; o uso passado da matéria-prima é só referência |
| [0030](0030-documentacao-oficial-em-cada-mudanca.md) | Cada mudança consulta a documentação oficial dos tópicos que usa: o sumário cobre toda API importada, e o CI reprova o PR sem a anotação do que a página confirmou |
| [0031](0031-transacao-de-dentro-com-pool-proprio.md) | A transação de dentro (`REQUIRES_NEW`) usa um pool próprio de 2 conexões, para não disputar a conexão com quem espera por ela |
| [0032](0032-o-detekt-conhece-os-tipos.md) | O detekt roda com os tipos do módulo (`detektMain`), e o limite de 7 parâmetros vale de verdade: serviço grande se divide por caso de uso, rota com muitos filtros recebe um objeto de consulta |
| [0033](0033-o-login-volta-sempre-para-a-raiz.md) | O login e o "Sair" voltam sempre para a raiz; a tela pedida pelo link fica guardada na aba e só é retomada se for uma rota da aplicação |
| [0034](0034-keycloak-26-8-tema-v2-e-retorno-fixo.md) | Keycloak 26.8 com o tema sobre o `keycloak.v2`, o endereço de retorno exato e "Esqueceu sua senha?" só em versão com a correção do link |
| [0035](0035-subproduto-vira-produto-intermediario.md) | Subproduto passa a se chamar produto intermediário, da tela ao banco; as versões publicadas não são reescritas |
| [0036](0036-reset-das-migracoes.md) | Segunda consolidação das migrações em V1–V3 por módulo; o banco antigo é apagado depois da validação |
| [0037](0037-staging-antes-da-producao.md) | Todo merge vai primeiro para o staging; a produção espera a aprovação, confere que o staging ainda tem a versão e recebe o mesmo pacote |
| [0038](0038-financeiro-separado-ligado-pelo-menu.md) | O Financeiro é um sistema separado: o ERP guarda o endereço de cada cliente e o mostra no menu, em outra aba, a quem tem a permissão |
| [0039](0039-toda-unidade-mantem-um-administrador.md) | Toda unidade mantém um administrador; numa edição, o papel só sai pela mão do próprio titular, e só ele troca a própria senha e o próprio e-mail |
| [0040](0040-unidade-escolhida-por-aba.md) | A unidade aberta é de cada aba; o navegador lembra a última só para a aba nova |
| [0041](0041-os-com-andamento-e-outro-tipo.md) | A OS com o andamento (separações, terceiros e perda depois do roteiro) é outro tipo, o `OrderInWork`, que só o `OrderProgress` monta |
| [0042](0042-trava-da-fabrica-em-linha-propria.md) | A trava da fábrica é uma linha de `plant_lock`, para a qual nada aponta: gravar algo da fábrica não espera por quem a trava |
| [0043](0043-edicao-pela-revisao-da-tela.md) | A edição de um cadastro manda a revisão que a tela mostrava; se outra pessoa salvou antes, é recusada, e a tela mantém o que foi digitado |
| [0044](0044-a-oferta-de-pecas-fica-gravada-ate-ser-feita.md) | A oferta de peças às OS fica gravada com a entrada até ser feita: a que falhou é refeita na próxima entrada de qualquer peça ou na subida do sistema |
| [0045](0045-pecas-das-os-encerradas-num-total-gravado.md) | As peças da OS encerrada entram num total gravado, que a recontagem e a volta do terceiro movem junto; os movimentos de peças são somados pelo banco, e nenhuma leitura relê a história inteira |
| [0046](0046-saldo-de-material-gravado-na-conta.md) | O físico de cada material fica gravado na conta, somado pelo próprio lançamento no banco; a leitura do saldo não soma mais o razão, e a janela de consumo começa pela data |
| [0047](0047-contrato-por-consumidor.md) | O `-api` só guarda o que outro contexto usa; o tipo sem consumidor de fora mora no módulo dono, e o contrato com mais de 200 linhas se divide por consumidor (`stock-production-api`, `stock-planning-api`) |
| [0048](0048-dominio-sem-biblioteca-de-fora.md) | O domínio não usa biblioteca de JSON nem de imagem: o campo que some quando vazio é declarado no adaptador, por mix-in, e a foto é lida por uma porta, com as regras no domínio |
| [0049](0049-a-fabrica-sai-do-acesso.md) | Os setores, os parâmetros deles e o horário das equipes saem do Acesso para o módulo da Fábrica (`platform/plant`); a tela, as rotas, a autorização e a auditoria continuam no Acesso, e a autorização usa só o id do setor |
| [0050](0050-mapa-de-contextos.md) | O conceito que cruza módulos diz quem decide, quem guarda e quem consome, num mapa que o CI confere contra o glossário |
| [0051](0051-total-dos-lotes-de-terceiros-ja-liberados.md) | O lote de terceiros liberado entra uma vez num total da fábrica, a última trava do comando; o resumo e o Painel só leem um a um os outros |
| [0052](0052-sobra-de-cada-entrada-do-intermediario-gravada.md) | O que as baixas usaram de cada entrada do intermediário fica gravado nela, pelo próprio banco; a baixa lê só as entradas que ainda têm sobra |
| [0053](0053-movimentos-do-periodo-pela-data.md) | Cada ramo dos movimentos do período tem índice pela fábrica e pela data, e o estorno parte do próprio lançamento; o Painel de um dia não lê a história |
| [0054](0054-contar-o-estoque-e-do-administrador.md) | Só o administrador lança e estorna o inventário inicial, nos três saldos, e o ajuste para mais de peças; as outras entradas e saídas continuam como estavam |
| [0055](0055-ajuste-do-estoque.md) | O administrador ajusta qualquer dos quatro saldos para o que contou, a qualquer momento; a diferença vira um lançamento auditado, e o disponível pode ficar negativo |

## Formato

```markdown
# NNNN: título no presente

Data: dd/mm/aaaa. Situação: aceita | substituída pelo NNNN.

## Contexto
O problema e as restrições que existiam.

## Decisão
O que se faz, com os nomes reais do código.

## Consequências
O que fica mais fácil, o que fica mais difícil e qual teste protege a decisão.

## Justificativa na documentação
- [Título da página](https://endereco-oficial): o que a página diz e por que isso sustenta esta decisão.
```

**Todo ADR tem a justificativa na documentação.** Abra a página antes de citar e escreva só o que ela diz. A decisão que é regra do cliente diz isso numa frase e cita a documentação do mecanismo que a cumpre. `scripts/documentation.py` reprova o ADR sem ao menos um link oficial, de um site que o [sumário](../documentacao.md) já cita, com texto depois. Num ADR antigo, só essa seção é acrescentada; a decisão continua como foi escrita.
