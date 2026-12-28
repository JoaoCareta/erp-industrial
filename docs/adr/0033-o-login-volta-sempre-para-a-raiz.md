# 0033: o login volta sempre para a raiz

Data: 28/12/2026. Situação: aceita.

## Contexto

O login mandava ao Keycloak o endereço aberto como retorno, com a tela na query string (`?page=order&orderId=...`), e o "Sair", a origem. Como cada tela tem um endereço, o cliente `erp-web` precisava aceitar qualquer caminho da origem (`https://endereço/*`).

## Decisão

- **Um endereço de volta só:** a origem com a barra (`https://endereço/`), no primeiro login, no login repetido quando a sessão acaba e no "Sair" (`redirectUri` em `frontend/packages/app/src/main.tsx`).
- **A tela pedida fica na aba.** `rememberRoute` (`loginReturn.ts`) guarda a query string no `sessionStorage` antes de ir ao login, e `resumeRoute` a devolve ao endereço depois de entrar, uma vez só. O retorno sem tela guardada abre a primeira liberada, como antes.
- **O texto guardado não vira endereço.** A tela retomada é lida e remontada pelas rotas da aplicação (`fromSearch` e `toSearch`): o que não for uma delas é ignorado, e a origem nunca muda.
- O realm aceita só esse endereço. Um realm que ainda aceita `/*` funciona com esta tela; a tela antiga não funciona com o realm novo, então a tela vai antes do realm.

## Consequências

- O link que o e-mail de "Esqueceu sua senha?" abre em outra aba termina na primeira tela, e não na que foi pedida.
- Quem abre um link, para na tela de login e digita outro endereço sem tela na mesma aba entra na tela do link.
- Testes que protegem a decisão: `login-return.test.tsx › o login e o Sair voltam sempre à raiz, e o link direto retoma a tela pedida depois de entrar`, `login-return.test.tsx › o destino guardado que não é da aplicação é ignorado: %s` e `login-return.test.tsx › a renovação que cai com a rede mantém a tela; a que o servidor recusa pede login e guarda a tela`.

## Justificativa na documentação

- [Keycloak: JavaScript adapter](https://www.keycloak.org/securing-apps/javascript-adapter): manda registrar os endereços de retorno do cliente o mais específicos possível, porque o contrário pode abrir uma falha de segurança; e o `redirectUri` do `init` é o retorno padrão do login e do logout, que é onde esta decisão o fixa.
- [RFC 9700, seções 2.1 e 4.1](https://www.rfc-editor.org/rfc/rfc9700.html): o servidor de autorização deve comparar o endereço de retorno por igualdade, e não por padrão, e o cliente não pode expor um redirecionador aberto; por isso a tela guardada só é aceita quando é uma rota da aplicação.
- [MDN: sessionStorage](https://developer.mozilla.org/en-US/docs/Web/API/Window/sessionStorage): o que se guarda vale só para aquela aba, sobrevive à recarga e some quando ela fecha, que é o tempo de ir ao login e voltar.
