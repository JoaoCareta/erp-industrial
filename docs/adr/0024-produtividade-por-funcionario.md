# 0024: a produtividade de cada pessoa sai dos apontamentos da conta dela

Data: 16/12/2026. Situação: aceita. Completa a [0021](0021-produtividade-e-manutencao.md).

## Contexto

O cliente pediu a produtividade de cada funcionário e escolheu ver o total por pessoa, com os apontamentos dela ao clicar no nome. O ERP grava em cada apontamento a conta que estava no sistema; a tela de apontar não pergunta quem fez o serviço.

## Decisão

- A pessoa é a conta que apontou, pelo assunto do login, que não muda com o nome. Dois homônimos são duas linhas, e quem muda de nome continua numa só, com o nome do apontamento mais recente do período.
- A linha da pessoa soma os mesmos apontamentos e minutos da ficha que somam a do setor (`WorkedPeople` e `WorkedPeriod` usam a mesma conta): as pessoas de um setor fecham com ele.
- O setor é o da etapa apontada, e não o da equipe da pessoa: quem ajuda outro setor aparece nele.
- Ver nomes é uma permissão própria, `productivity.data.people`, que vale num setor. A caixa se chama "Produtividade por funcionário", e não "Nomes dos responsáveis" como nos outros módulos, porque abre também as peças, as perdas e o tempo de cada pessoa. Sem ela o relatório vem sem pessoas (`people` nulo) e a lista é recusada; quem a tem num setor só recebe a parte dele, sem saber que há outra.
- A lista dos apontamentos é outra rota, em páginas pela ordem de gravação. O setor é resolvido antes, pelas etapas que a pessoa apontou no período, e a página é cortada só com as que aparecem. Cortar primeiro, como na lista de OS, deixaria páginas vazias e mostraria que há apontamento em outro setor.
- `StageOutput.done` entrega cada apontamento com a pessoa e o dia da fábrica. Os dias com apontamento saem dele, e `activeDays` deixou a porta.

## Alternativas

- Perguntar na tela de apontar quem fez o serviço: acerta quando um líder aponta por todos, mas muda a rotina de quem aponta e não corrige o que já foi gravado.
- Porcentagem por pessoa: o horário é da equipe, em postos ([0021](0021-produtividade-e-manutencao.md)). Dividir as horas entre as pessoas inventaria um número.
- Somar no banco: a conta do setor e a da pessoa ficariam em dois lugares.

## Consequências

- Quem aponta com o login de outra pessoa soma na conta dela, e nada no sistema mostra isso. Cada funcionário precisa do próprio login.
- O relatório lê os apontamentos do período um a um. Com 50 mil num ano, o ano inteiro leva 1,3 s e uma semana, 0,3 s; com centenas de milhares, o índice `(plant_id, occurred_at)` entra.
- Não há meta nem comparação entre pessoas: a tela mostra peças, perdas, dias, média por dia e o tempo produzido.
- `WorkedPeopleTest` protege a conta, `PeopleProductivityFlowTest` quem vê o quê e a lista em páginas, e `productivity-people.test.tsx` a tela.

## Justificativa na documentação

Mostrar nomes por permissão, sem porcentagem por pessoa, é decisão do cliente. A documentação sustenta quem é a pessoa:

- [RFC 7519, seção 4.1.2](https://www.rfc-editor.org/rfc/rfc7519.html): o `sub` identifica o titular do token e é único dentro do emissor. Por isso a soma é pela conta do login, e não pelo nome, que se repete e muda.
- [Spring Security: autorização](https://docs.spring.io/spring-security/reference/7.0/servlet/authorization/authorize-http-requests.html): negar o que não foi liberado evita esquecer uma regra. Sem `productivity.data.people`, o relatório vem sem pessoas.
