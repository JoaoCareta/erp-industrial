# Documentação do ERP Industrial

- [Preparar, subir e verificar o projeto](../README.md)
- [Plano mestre, glossário dos contextos e decisões arquiteturais](plano-mestre.md)
- [Glossário (interface em português, código em inglês)](glossario.md)
- [Decisões de arquitetura (ADR)](adr/README.md), em especial os [módulos por contexto (ADR 0012)](adr/0012-modulos-por-contexto.md), e [como criar uma feature, passo a passo](como-criar-feature.md)
- [Mapa de comportamento: cada tela, botão, rota e permissão, com o teste que a prova](comportamento/)
- Registro: [plano da modularização](plano-modularizacao.md) e a [prova de equivalência](qa/modularizacao-2026-12-05.md)
- [Requisitos industriais e vínculos às fórmulas do Excel](aderencia-requisitos-industriais.md)
- [Escopo das três entregas, matriz de aceite e decisões em aberto](plano-fundacao-acesso-engenharia.md)
- Registro: [plano de conformidade arquitetural](plano-arquitetura-alvo.md) e [plano da volta ao 10/10](plano-volta-ao-10.md)
- Registro: [avaliação de arquitetura e o que mudou, 30/12/2026](qa/dez-de-dez-2026-12-30.md)
- Registro: [entregas do piloto na fábrica toda](plano-piloto-fabrica.md)
- [Sequência de implementação das funções da planilha após a PR #5](plano-paridade-industrial.md)
- [Implementar as regras da fábrica e os painéis de detalhe de Terceiros e Montagem](plano-regras-e-paineis-industriais.md)
- [Rodada do painel geral da fábrica e da entrada de intermediários](plano-painel-geral-fabrica.md)
- [Validação do ERP contra as células da planilha da fábrica](validacao-planilha-fabrica.md)
- Registro: [plano e resultado das quatro entregas de 26/11](plano-quatro-entregas.md)
- Registro: [plano do estoque de peças](plano-estoque-de-pecas.md)
- Registro: [composição em camadas e custo calculado: matéria-prima → produto intermediário → peça → produto, com aviso de falta e baixa automática](plano-composicao-por-peca.md)
- [Transferir e conferir os dados de uma instalação PostgreSQL no MariaDB](migracao-mariadb.md)
- [Publicação na hospedagem da Mundo Eduk e deploy após merge](deploy.md)
- [Versões e referências oficiais](versoes.md) e a [documentação oficial por tópico](documentacao.md), consultada em cada mudança ([ADR 0030](adr/0030-documentacao-oficial-em-cada-mudanca.md))
- [Contrato HTTP OpenAPI](openapi.json)

**Fronteiras.** Acesso mantém contas, equipes, concessões e auditoria. Fábrica mantém os setores e o horário de trabalho das equipes. Engenharia mantém cadastros, rascunhos e publicações. Os identificadores UUID de material e unidade fazem parte do contrato com Estoque. Uma ficha publicada identifica um produto e uma versão numérica. Cada linha de peça representa quantidade por kit e contém as etapas em ordem. Cada linha de material representa consumo por produto na unidade de referência. Os registros publicados guardam cópias das descrições e unidades.

**Homologação.** Os exemplos de Corte e Pintura e o roteiro do kit são sintéticos. As quantidades industriais, dimensões, matriz de concessões e papéis para publicação permanecem sujeitos à validação de D0 pela fábrica.

**Estoque.** Engenharia fornece a referência de material e unidade. Estoque mantém o saldo por fábrica e o extrato de inventário inicial, entradas e estornos. Cada comando de lançamento tem uma chave própria para reenvio. [Roteiro das 100 placas](../README.md#conferir-o-estoque-no-ambiente-de-demonstração)

**Produção.** A OS fixa uma ficha publicada, suas peças e o roteiro no momento da criação. A liberação reserva todos os materiais em uma única transação; se faltar algum, **Liberar mesmo assim** reserva só o disponível e grava a falta, que as próximas entradas cobrem. O estoque disponível corresponde ao físico menos o reservado. [Criar e liberar a OS da Vila Natalina](../README.md#criar-e-liberar-a-os-da-vila-natalina)

**Kanban e apontamento.** Produção guarda a quantidade processada por peça e etapa. Estoque registra o consumo efetivo contra a reserva da ordem. Ambos são confirmados na mesma transação. [Acompanhar a OS no Kanban](../README.md#acompanhar-a-os-no-kanban)
