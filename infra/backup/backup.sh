#!/bin/bash
# Cópia diária do banco do ERP e do banco do login, na própria conta da hospedagem. Ver "Backup diário" em docs/deploy.md.
# O nome do banco sai do endereço que os serviços usam: uma troca de banco não deixa o backup para trás.
set -uo pipefail
umask 077
cd "$HOME/erp-runtime/backup" || exit 1
# A conta não lê o journal: o motivo da última falha fica aqui, e o arquivo vazio diz que deu certo.
exec 2> ultimo-erro.log

copy() {
  local name=$1 url=${2%%\?*} user=$3 password=$4
  local part=./$name.part
  # Uma conta sem o privilégio TRIGGER para aqui: a cópia sem os gatilhos não serviria para restaurar.
  MYSQL_PWD=$password mariadb-dump --single-transaction --quick --skip-lock-tables --hex-blob --routines --triggers \
      --host=127.0.0.1 --user="$user" "${url##*/}" | gzip > "$part" \
    && gunzip -c "$part" | tail -1 | grep 'Dump completed' > /dev/null \
    && mv "$part" "./$name-$(date +%F).sql.gz" \
    && find . -maxdepth 1 -type f -name "$name-????-??-??.sql.gz" -mtime +29 -delete \
    && return 0
  rm -f "$part"
  echo "Backup de $name falhou; as cópias anteriores continuam na pasta." >&2
  return 1
}

# As duas sempre rodam: a falha de uma não impede a outra, e qualquer falha deixa o serviço em failed.
failed=0
copy erp "$DB_URL" "$DB_MIGRATE_USER" "$DB_MIGRATE_PASSWORD" || failed=1
copy login "$KC_DB_URL" "$KC_DB_USERNAME" "$KC_DB_PASSWORD" || failed=1
exit "$failed"
