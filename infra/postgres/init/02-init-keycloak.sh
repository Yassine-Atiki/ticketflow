#!/bin/sh
# The official image runs this script only when initializing an empty PGDATA.
(
    set +x
    set -eu

    if [ -z "${KC_DB_NAME:-}" ] || [ -z "${KC_DB_USERNAME:-}" ] || [ -z "${KC_DB_PASSWORD:-}" ]; then
        printf '%s\n' 'Skipping Keycloak database initialization: KC_DB_NAME, KC_DB_USERNAME and KC_DB_PASSWORD are required.'
        exit 0
    fi

    carriage_return=$(printf '\r')
    newline='
'
    case "$KC_DB_PASSWORD" in
        *"$carriage_return"*|*"$newline"*)
            printf '%s\n' 'KC_DB_PASSWORD must be on a single line.' >&2
            exit 1
            ;;
    esac

    # Keep an existing database untouched, including when the role is missing.
    database_exists=$(
        PGHOST= PGHOSTADDR= psql --no-psqlrc --no-password --tuples-only --no-align \
            --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set ON_ERROR_STOP=1 <<'SQL'
\getenv keycloak_database KC_DB_NAME
SELECT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'keycloak_database');
SQL
    )
    if [ "$database_exists" = t ]; then
        printf '%s\n' 'Keycloak database already exists. Verify its owner and credentials before proceeding.' >&2
        exit 1
    fi

    # With no TTY, createuser reads the two prompts from stdin and sends a verifier.
    printf '%s\n%s\n' "$KC_DB_PASSWORD" "$KC_DB_PASSWORD" |
        PGHOST= PGHOSTADDR= createuser --no-password --pwprompt --username "$POSTGRES_USER" -- "$KC_DB_USERNAME"

    PGHOST= PGHOSTADDR= psql --no-psqlrc --no-password \
        --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set ON_ERROR_STOP=1 <<'SQL'
\getenv keycloak_database KC_DB_NAME
\getenv keycloak_role KC_DB_USERNAME
CREATE DATABASE :"keycloak_database" OWNER :"keycloak_role";
REVOKE CONNECT ON DATABASE :"keycloak_database" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"keycloak_database" TO :"keycloak_role";
SQL
)
