#!/bin/bash
# Refaz o banco do ERP do staging com uma cópia do da produção, no próprio servidor. A produção só é lida.
# O emissor de login muda em toda a cópia: as contas e os registros assinados passam a ser os do Keycloak do staging.
# As senhas não vêm junto (moram no Keycloak): depois da cópia, scripts/staging_login.py libera cada pessoa.
set -euo pipefail
umask 077
value() { local file=$1 key=$2; sed -n "s/^$key=//p" "$file" | tail -1 | tr -d '"'; }
schema() { local file=$1 url; url=$(value "$file" DB_URL); url=${url%%\?*}; echo "${url##*/}"; }

live_env=$HOME/erp-runtime/config/api.env
config=$HOME/.config/erp-industrial-staging
live=$(schema "$live_env")
staging=$(schema "$config/api.env")
[[ $staging = mundoluf_stg && $live != "$staging" ]] || { echo "O destino precisa ser mundoluf_stg; nada foi feito." >&2; exit 1; }
live_user=$(value "$live_env" DB_MIGRATE_USER); live_password=$(value "$live_env" DB_MIGRATE_PASSWORD)
user=$(value "$config/db.env" DB_MIGRATE_USER); password=$(value "$config/db.env" DB_MIGRATE_PASSWORD)
from() { MYSQL_PWD=$live_password "$@"; }
to() { MYSQL_PWD=$password mariadb -h 127.0.0.1 -u "$user" "$@"; }

live_issuer=$(value "$live_env" OIDC_ISSUER)
issuer=$(value "$config/api.env" OIDC_ISSUER)
dump=$(mktemp); trap 'rm -f "$dump"' EXIT
from mariadb-dump -h 127.0.0.1 -u "$live_user" --single-transaction --hex-blob --routines --triggers "$live" \
  | sed -E -e 's/ DEFINER=`[^`]+`@`[^`]+`//g' -e "s/ALTER DATABASE \`[^\`]+\`/ALTER DATABASE \`$staging\`/" -e "s#$live_issuer#$issuer#g" > "$dump"
tail -1 "$dump" | grep -q 'Dump completed'

# O endereço do Financeiro é de cada ambiente: o do staging sai do banco antes de ele ser refeito, já como o comando que o devolve.
finance_column() { to "$staging" -N -e "select count(*) from information_schema.columns where table_schema=database() and table_name='tenant' and column_name='finance_url'"; }
finance=""
found=$(finance_column)
if [[ $found = 1 ]]; then
  finance=$(to "$staging" -N --raw -e "select concat('update tenant set finance_url=', quote(finance_url), ' where group_id=', quote(group_id), ';') from tenant where finance_url is not null")
fi

systemctl --user stop erp-api-staging
# Do zero: uma tabela criada por uma versão mais nova do staging faria a migração dela falhar.
read -r charset collation < <(from mariadb -h 127.0.0.1 -u "$live_user" -N -e "select default_character_set_name, default_collation_name from information_schema.schemata where schema_name='$live'")
to -e "drop database \`$staging\`; create database \`$staging\` character set $charset collate $collation"
to "$staging" < "$dump"
# O dump troca a ordenação padrão do banco ao recriar os gatilhos; as próximas migrações dependem dela igual à da produção.
to -e "alter database \`$staging\` character set $charset collate $collation"
to "$staging" -e "update tenant set jwks_uri='$(value "$config/api.env" OIDC_JWKS)', web_host='$(echo "$issuer" | cut -d/ -f3)'"
# O da produção nunca fica na cópia. Se ela ainda não tem a coluna, a migração do staging a cria vazia, e o endereço volta depois dela.
found=$(finance_column)
if [[ $found = 1 ]]; then to "$staging" -e "update tenant set finance_url=null; $finance"; finance=""; fi

counts() { local t; for t in $("$@" -N -e "select table_name from information_schema.tables where table_schema=database() and table_type='BASE TABLE' order by 1"); do echo "$t $("$@" -N -e "select count(*) from \`$t\`")"; done; }
diff <(counts from mariadb -h 127.0.0.1 -u "$live_user" "$live") <(counts to "$staging") || { echo "As contagens diferem: o staging ficou parado." >&2; exit 1; }
systemctl --user start erp-api-staging
for _ in $(seq 1 30); do curl -sf -o /dev/null "http://127.0.0.1:$(value "$config/api.env" SERVER_PORT)/api/ready" && { [[ -z $finance ]] || to "$staging" -e "$finance"; echo "Dados de $live copiados para $staging; API pronta."; exit 0; }; sleep 2; done
echo "Dados copiados, mas a API do staging não ficou pronta." >&2; exit 1
