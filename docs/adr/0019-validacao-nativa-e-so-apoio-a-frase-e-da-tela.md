# 0019: a validação nativa do navegador é só apoio; a frase é da tela

Data: 12/12/2026. Situação: aceita.

## Contexto

No terceiro dia de teste, três campos numéricos (Conferir kits, Nova OS e Kits para simular) tinham `min`/`max` e `required`, e o navegador respondia ao envio fora da faixa com a bolha dele ("O valor deve ser menor ou igual a 17"): em inglês ou em português do sistema operacional, sem o nome do que está em jogo e sem marcar o campo para quem usa leitor de tela. Em dois deles a tela já tinha a frase certa, e a bolha a cobria. O `min`/`max` ajuda a seta do campo, então tirá-lo piora a digitação.

## Decisão

- **O navegador não decide o que a tela sabe dizer.** O campo com `min`/`max` que ajuda a seta fica com o atributo; quando a tela já tem a frase da recusa, ela a mostra em `role="alert"` junto do campo, marca o campo com `aria-invalid` e cala a bolha pelo evento `invalid`.
- **Uma peça só.** `quiet(refused)` (`frontend/packages/shared/src/ui/forms.ts`) devolve o `onInvalid` que cancela a bolha e devolve o foco ao campo; sem `refused` ele não faz nada. `refused` só vale com a frase visível, senão o campo ficaria sem frase e sem bolha.
- **O que fica de fora.** O campo vazio com `required` continua com a bolha nativa; a decisão cobre só a faixa que a tela sabe explicar.
- **A tela e o servidor concordam.** A frase repete a recusa do servidor (o servidor continua recusando o que passa da faixa).

## Consequências

- Conferir kits ("A conferência cabe até 17 kits: é o que está em «Por conferir»."), Nova OS ("Informe de 1 a 1.000.000 kits na OS.") e Kits para simular ("Informe de 1 a 1.000.000 kits.") dizem a mesma frase na tela, marcam o campo e não enviam.
- Campo novo com `min`/`max` e frase própria usa o `quiet`; campo sem frase segue com a validação do navegador.
- Testes que protegem a decisão: `shared.test.tsx › quiet cala a bolha do navegador só quando a tela já mostra a frase do campo`, `production.test.tsx › a conferência acima do Por conferir diz a frase, marca o campo e não envia`, `production.test.tsx › o lote da Nova OS fora da faixa marca o campo e o Criar OS não envia` e `planning.test.tsx › Kits para simular vai até o teto de 1.000.000 kits e diz o limite em kits`.

## Justificativa na documentação

- [HTML: validação do formulário](https://html.spec.whatwg.org/multipage/form-control-infrastructure.html): o evento `invalid` pode ser cancelado, e o campo cancelado sai da lista que o navegador avisa ao usuário. É o que `quiet` faz, só quando a tela já mostra a frase.
- [MDN: aria-invalid](https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Attributes/aria-invalid): com o valor inválido ou fora da faixa, marque `aria-invalid="true"` e diga o erro, de preferência com a forma de corrigir.
- [MDN: validação de formulário](https://developer.mozilla.org/en-US/docs/Web/HTML/Guides/Constraint_validation): a validação no navegador não substitui a do servidor, que deve ser coerente com ela. A frase da tela repete a recusa do servidor.
