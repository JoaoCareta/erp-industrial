# 0030: cada mudança consulta a documentação oficial

Data: 28/12/2026. Situação: aceita. Estende o [0013](0013-harness-confere-o-comportamento.md) com uma regra no item 10.

## Contexto

O `AGENTS.md` mandava consultar a fonte oficial antes de usar uma API, e nada cobrava. Em 28/12/2026, uma busca no histórico das sessões do Claude Code neste projeto (de 02/12 em diante) não achou nenhuma consulta ao Context7. O [catálogo](../versoes.md) lista o manual de cada dependência, mas não a página do recurso que o código usa: quem mexe numa transação encontrava ali a capa do Spring Boot, não a página de `@Transactional`.

O dono do produto pediu, em 28/12/2026, que cada modificação consulte a documentação para confirmar o uso mais correto possível.

## Decisão

- [`docs/documentacao.md`](../documentacao.md) lista cada tópico usado no código com a página oficial específica e o padrão que o reconhece: nome importado, arquivo ou trecho de texto.
- `scripts/documentation.py` reprova a API externa importada que não tem tópico no sumário (`scripts/test_documentation.py`, no Fast e no CI).
- `scripts/documentation.py --base <ref>` lista os tópicos que as linhas novas do diff usam. O Fast mostra a lista antes do push.
- No PR, o job "Scripts e contrato" roda o mesmo script com `--evidence` e reprova o tópico sem uma linha em "Documentação consultada" com o link e o que a página confirmou.
- **Todo ADR traz a seção "Justificativa na documentação"**, com ao menos um link oficial, o que a página diz e por que isso sustenta a decisão. O dono do produto pediu em 28/12/2026: "Toda ADR DEVE conter justificativa com documentação". A regra do cliente é dita como tal e cita a documentação do mecanismo que a cumpre. O mesmo script reprova o ADR sem ela, e os 30 primeiros ganharam a seção sem mudar o que já estava escrito.
- A consulta é pelo Context7, com a versão do catálogo, ou pela página oficial. Documentação e código gerado não contam como uso.

## Consequências

- A regra vale para qualquer agente e para quem edita à mão, porque é cobrada no PR, e não num gancho de uma ferramenta.
- O CI confere que a anotação e a justificativa existem, não que a leitura aconteceu nem que a conclusão está certa. Isso continua com a revisão.
- O tópico é achado pelo nome importado que aparece numa linha nova. A chamada por uma variável (`jdbc.update(...)`) não traz o nome do tipo; para esses casos o sumário usa `texto:`.
- Um PR grande anota muitos tópicos. A anotação é curta de propósito: uma linha por tópico.
- Atualizar uma dependência pede rever os links com versão no endereço.

## Justificativa na documentação

- [Context7](https://github.com/upstash/context7): entrega ao agente a documentação da versão pedida, direto da fonte, para evitar API inexistente e resposta de versão antiga. É a consulta que a regra pede.
- [GitHub: verificações de status](https://docs.github.com/en/pull-requests/collaborating-with-pull-requests/collaborating-on-repositories-with-code-quality-features/about-status-checks): a verificação obrigatória num branch protegido precisa passar antes do merge. Por isso a regra é cobrada no CI.
- [GitHub: modelo de PR](https://docs.github.com/en/communities/using-templates-to-encourage-useful-issues-and-pull-requests/about-issue-and-pull-request-templates): o conteúdo do modelo aparece sozinho na descrição do PR, e é ali que a seção "Documentação consultada" espera a anotação.
