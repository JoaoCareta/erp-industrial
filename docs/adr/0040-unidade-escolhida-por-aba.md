# 0040: a unidade aberta é de cada aba

Data: 29/12/2026. Situação: aceita.

## Contexto

Quem cuida de mais de uma unidade abre uma em cada aba. A conferência do contexto, a cada 10 s, no foco e ao voltar à aba, não pode levar para uma aba a escolha feita em outra: a tela trocaria de unidade e o que se preenchia nela seria descartado.

## Decisão

- A unidade aberta vive no estado da aba e só muda quando a pessoa escolhe outra nela, ou quando o servidor deixa de liberá-la.
- O navegador lembra a última escolhida (`erp.plant.<accountId>`), que só serve para a aba sem unidade: a nova ou a recarregada.
- O valor lembrado só vale se o servidor ainda listar a unidade para a conta.
- A regra mora em `currentPlant`, em `frontend/packages/app/src/plantPreference.ts`.

## Consequências

- Duas unidades lado a lado funcionam, cada uma na sua aba.
- Recarregar uma aba abre a última unidade escolhida no navegador, que pode ter sido escolhida em outra.
- Protegem a decisão, em `frontend/tests/account-context.test.tsx`: `keeps the unit chosen in this tab when another tab chooses a different one` e `leaves the unit when the server no longer releases it`.

## Justificativa na documentação

- [MDN: localStorage](https://developer.mozilla.org/en-US/docs/Web/API/Window/localStorage): o armazenamento é separado só por origem, então todas as abas do ERP leem o mesmo valor. Por isso ele não pode decidir a unidade de uma aba que já tem a sua.
- [React: useState](https://react.dev/reference/react/useState): a função passada ao `set` recebe o estado pendente, devolve o próximo e tem de ser pura. É por ela que a conferência parte da unidade da aba.
