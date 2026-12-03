# Troca dos segredos da produção

Atende o item P6.7 da auditoria (achados 4.1 e 4.7).

**Quando trocar:**
- a cada 90 dias;
- na saída de alguém que teve acesso ao servidor;
- na hora, quando houver suspeita de vazamento.

Tudo roda no servidor, como `mundoluf`, pelo SSH. Nenhum passo mostra um segredo na tela.

## Onde ficam

| Segredo | Arquivo | Usado por |
|---|---|---|
| Senha da conta de dados da API (`DB_PASSWORD`) | `~/erp-runtime/config/api.env` e `~/.config/erp-industrial/db-app.env` | `erp-api` |
| Senha da conta das migrações (`DB_MIGRATE_PASSWORD`) | `~/erp-runtime/config/api.env` | `erp-api`, na subida (Flyway) |
| Senha do banco do Keycloak (`KC_DB_PASSWORD`) | `~/erp-runtime/config/kc.env` | `erp-keycloak` |
| Segredo do cliente `erp-directory` (`ERP_DIRECTORY_SECRET`) | `~/.config/erp-industrial/directory.env` | `erp-api` (cadastro de logins) |
| Token do GitHub para baixar versões | `~/.config/erp-industrial/actions-token` | `erp-pull-release` |

Todos com modo 600.

## Senhas de banco: um comando por conta

O script `scripts/rotate_secrets.py` fica no servidor em `~/.local/lib/erp-industrial/`, junto do `deploy_release.py`.

```sh
python3 ~/.local/lib/erp-industrial/rotate_secrets.py app
python3 ~/.local/lib/erp-industrial/rotate_secrets.py migrate
python3 ~/.local/lib/erp-industrial/rotate_secrets.py identity
```

Cada execução:
1. faz a conta trocar a própria senha no MariaDB (`SET PASSWORD`);
2. grava a senha nova nos arquivos da tabela;
3. reinicia o serviço;
4. espera `/api/ready` (ou o realm, no Keycloak) responder.

Se algum passo falhar, o script devolve a senha antiga ao banco e aos arquivos, reinicia de novo e termina com "Troca desfeita". A API fica fora do ar só durante o reinício, cerca de 20 s; o Keycloak, cerca de 17 s.

**Depois:**
- Se a troca foi da conta `app`, confira que um login e uma tela de dados funcionam.
- Se o painel do CWP guardar a senha das contas de banco, atualize lá também. O CWP não regrava a senha sozinho.

## Segredo do diretório (Keycloak)

O cliente `erp-directory` só tem `manage-users` e não consegue trocar o próprio segredo. A troca usa o acesso de emergência ao Keycloak, que não fica ativo no dia a dia:

1. Crie o cliente de administração temporário (`kc.sh bootstrap-admin service ...`), com o Keycloak parado e o segredo gerado no próprio servidor. Depois suba o Keycloak.
2. Gere o segredo novo e grave direto no arquivo, sem mostrar:
   ```sh
   id=$(kcadm.sh get clients -r industrial -q clientId=erp-directory --fields id --format csv --noquotes)
   kcadm.sh create "clients/$id/client-secret" -r industrial >/dev/null
   novo=$(kcadm.sh get "clients/$id/client-secret" -r industrial --fields value --format csv --noquotes)
   sed -i "s|^ERP_DIRECTORY_SECRET=.*|ERP_DIRECTORY_SECRET=$novo|" ~/.config/erp-industrial/directory.env
   unset novo
   ```
3. Reinicie o `erp-api` e rode `~/.local/lib/erp-industrial/check-directory`, que confere o acesso ao diretório.
4. Apague o cliente de administração temporário e confirme que o segredo dele recebe 401.

O segredo antigo deixa de valer no passo 2. Entre os passos 2 e 3, o cadastro de logins falha com "Diretório indisponível"; o resto do ERP continua funcionando.

## Token do GitHub

O token de `actions-token` é de acesso fino, só leitura de Actions do repositório, com validade de no máximo 90 dias.

1. Gere um novo no GitHub antes do vencimento.
2. Grave com `install -m 600 /dev/stdin ~/.config/erp-industrial/actions-token` e cole o token.
3. Apague o token antigo no GitHub.

## Registro

Anote cada troca (data, segredo, quem fez e resultado) no registro de operações da instalação, junto dos ensaios de restauração.
