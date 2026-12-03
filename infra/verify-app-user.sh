#!/bin/sh
# Auditoria P4.1: na verificação, a API usa erp_app (só dados) e as migrações usam erp, o dono do esquema.
set -eu
mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" <<SQL
create user 'erp_app'@'%' identified by '$ERP_APP_PASSWORD';
grant select, insert, update, delete, create temporary tables, lock tables, execute on \`erp\`.* to 'erp_app'@'%';
SQL
