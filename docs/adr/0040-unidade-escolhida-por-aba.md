# 0040: a unidade aberta é de cada aba

Data: 29/12/2026. Situação: aceita.

## Contexto

Quem cuida de mais de uma unidade abre uma em cada aba. A conferência do contexto, a cada 10 s, no foco e ao voltar à aba, não pode levar para uma aba a escolha feita em outra: a tela trocaria de unidade e o que se preenchia nela seria descartado.

## Decisão

- A unidade aberta vive no estado da aba e só muda quando a pessoa escolhe outra nela, ou quando o servidor deixa de liberá-la.
- A unidade aberta fica também no `sessionStorage`, que é de cada aba: recarregar não troca de unidade. Só se grava quando a conta tem mais de uma.
- A última escolhida fica no `localStorage`, e só serve para a aba nova, que ainda não tem a sua. As duas chaves são `erp.plant.<accountId>`.
- O valor guardado só vale se o servidor ainda listar a unidade para a conta. Se a unidade da aba deixa de ser liberada, a aba vai para a lembrada, se ainda liberada, ou pede a escolha.
- A leitura e a gravação ficam em `frontend/packages/app/src/plantPreference.ts`.

## Consequências

- Duas unidades lado a lado funcionam, cada uma na sua aba.
- Uma aba nova abre a última unidade escolhida no navegador, que pode ter sido escolhida em outra.
- A aba duplicada herda a unidade da aba original.
- Protegem a decisão, em `frontend/tests/account-context.test.tsx`: `keeps the unit chosen in this tab when another tab chooses a different one`, `keeps the unit of this tab after a reload when another tab chose a different one`, `opens the only unit left when the server revokes the others` e `leaves the unit when the server no longer releases it`.

## Justificativa na documentação

- [MDN: localStorage](https://developer.mozilla.org/en-US/docs/Web/API/Window/localStorage): o armazenamento é separado só por origem, então todas as abas do ERP leem o mesmo valor. Por isso ele não pode decidir a unidade de uma aba que já tem a sua.
- [MDN: sessionStorage](https://developer.mozilla.org/en-US/docs/Web/API/Window/sessionStorage): o que se guarda é separado por origem e por aba e sobrevive à recarga e à restauração da aba. Por isso é nele que fica a unidade da aba.
- [React: useState](https://react.dev/reference/react/useState): a função passada ao `set` recebe o estado pendente, devolve o próximo e tem de ser pura. É por ela que a conferência parte da unidade da aba.
