#!/bin/sh
set -eu
case "${1:-}" in
    health)
        MYSQL_PWD="$(cat /run/secrets/mysql-runtime)" exec mysql --protocol=TCP --host=mysql --port=3306 \
            --ssl-mode=VERIFY_IDENTITY --ssl-ca=/run/db-tls/ca.pem --connect-timeout=4 \
            --user=unispace_runtime --database=unispace_staging --batch --skip-column-names --execute='SELECT 1'
        ;;
    dump)
        MYSQL_PWD="$(cat /run/secrets/mysql-backup)" exec mysqldump --protocol=TCP --host=mysql --port=3306 \
            --ssl-mode=VERIFY_IDENTITY --ssl-ca=/run/db-tls/ca.pem --user=unispace_backup \
            --single-transaction --quick --hex-blob --no-tablespaces --set-gtid-purged=OFF \
            --skip-add-drop-table --skip-add-locks unispace_staging
        ;;
    import)
        [ "${MYSQL_DATABASE:-}" = unispace_staging_restore ]
        MYSQL_PWD="$(cat /run/secrets/mysql-root)" exec mysql --protocol=socket --user=root --database=unispace_staging_restore
        ;;
    restore-schema-count)
        [ "${MYSQL_DATABASE:-}" = unispace_staging_restore ]
        [ "$(cat /proc/1/comm)" = mysqld ]
        MYSQL_PWD="$(cat /run/secrets/mysql-root)" exec mysql --protocol=socket --user=root --batch --skip-column-names \
            --execute="SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='unispace_staging_restore'"
        ;;
    restore-history)
        [ "${MYSQL_DATABASE:-}" = unispace_staging_restore ]
        MYSQL_PWD="$(cat /run/secrets/mysql-root)" exec mysql --protocol=socket --user=root --database=unispace_staging_restore \
            --batch --skip-column-names --execute="SELECT CONCAT(version, ':', checksum) FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank"
        ;;
    *) exit 64 ;;
esac
