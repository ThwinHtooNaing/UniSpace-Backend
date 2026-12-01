#!/bin/sh
(
    set -eu
    [ "${MYSQL_DATABASE:-}" = unispace_staging ]
    read_password() {
        value=$(cat "$1")
        case "$value" in *[!0-9a-f]*) exit 1 ;; esac
        [ "${#value}" -eq 64 ]
        printf '%s' "$value"
    }
    runtime=$(read_password /run/secrets/mysql-runtime)
    migrator=$(read_password /run/secrets/mysql-migrator)
    backup=$(read_password /run/secrets/mysql-backup)
    MYSQL_PWD="$(read_password /run/secrets/mysql-root)" mysql --protocol=socket --user=root <<SQL
CREATE USER 'unispace_runtime'@'%' IDENTIFIED BY '$runtime' REQUIRE SSL;
CREATE USER 'unispace_migrator'@'%' IDENTIFIED BY '$migrator' REQUIRE SSL;
CREATE USER 'unispace_backup'@'%' IDENTIFIED BY '$backup' REQUIRE SSL;
GRANT SELECT, INSERT, UPDATE, DELETE ON unispace_staging.* TO 'unispace_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES ON unispace_staging.* TO 'unispace_migrator'@'%';
GRANT SELECT, SHOW VIEW, TRIGGER ON unispace_staging.* TO 'unispace_backup'@'%';
SQL
)
