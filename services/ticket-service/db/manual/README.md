# Manual database change

## Prepare PostgreSQL before starting Ticket Service

Create the Ticket database and its application role using the project's PostgreSQL
provisioning or your database administrator. From the project root, use a migration
account that can create tables, update existing tables and grant access to the
application role. For the local Docker database, the account is `postgres`.

```powershell
docker cp services/ticket-service/db/manual ticketflow-postgres:/tmp/ticket-migrations
docker exec ticketflow-postgres psql -X -U postgres -d ticket_db -v ticket_role=ticket_user -f /tmp/ticket-migrations/apply.sql
```

With a local PostgreSQL client, use `psql -X -U <migration_user> -d ticket_db -v ticket_role=ticket_user -f services/ticket-service/db/manual/apply.sql`.
The script creates the base ticket table on a fresh database, validates the booking
constraint on an existing database, then applies 002 (outbox), 003 (encrypted code),
004 (code fingerprint), 005 (outbox retries), 006 (verification rate limit), 007 (check-in),
008 (check-in audit), and 009 (booking cancellation state)
in order. It stops on the first
error and can be run again. Resolve legacy booking line values as described below
if 001 fails. Run it even when the relay is disabled because ticket issuance
always writes to the outbox. Start Ticket Service after the script succeeds.

Migration 008 records successful check-ins from its installation onward. The
application role can insert audit records. Historical admissions are preserved.

## Ticket control codes

On an existing Ticket database, apply `003_ticket_control_code.sql` before running
the updated service. The first authorized detail request fills in the encrypted code
for an older ticket. New tickets receive their code at issuance.

Set `TICKET_CONTROL_CODE_KEY` at runtime to a Base64 encoded random 32-byte key,
stored outside Git. Keep the same key for all instances and restarts that use
the same database. Stored ciphertext identifies this key as `v1`. Changing the
key requires migrating existing ciphertext first.

The service indexes codes already stored as ciphertext at startup without changing
the original codes or ticket identifiers. In local PowerShell, load the same key
for each restart from your ignored `.env` file before running Maven:

```powershell
$keyLine = Get-Content .env | Where-Object { $_ -match '^TICKET_CONTROL_CODE_KEY=' } | Select-Object -First 1
if (-not $keyLine) { throw 'Set TICKET_CONTROL_CODE_KEY in your local secret configuration.' }
$env:TICKET_CONTROL_CODE_KEY = $keyLine.Substring('TICKET_CONTROL_CODE_KEY='.Length)
.\mvnw.cmd -pl services/ticket-service spring-boot:run
```

`001_ticket_booking_unit.sql` updates an existing `public.tickets` table. It is a manual script, not an automatically run Flyway migration. Coordinate the migration mechanism with the team before shared deployment.

Review and back up the target database before running the script with a PostgreSQL client configured to stop on errors. An existing `tickets` table is required. Rows with missing line or unit values and duplicate business keys must be resolved before the script can finish; it deliberately does not invent values for existing tickets. The script uses a transaction and can be applied again if the schema already matches.

For example, after reviewing the file and connecting to the intended database:

```powershell
psql -v ON_ERROR_STOP=1 -d ticket_db -f services/ticket-service/db/manual/001_ticket_booking_unit.sql
```

## Existing tickets

If `unit_index` does not yet exist, add it before checking existing rows:

```sql
ALTER TABLE public.tickets ADD COLUMN IF NOT EXISTS unit_index integer;
```

Run this separately before filling existing rows: the migration transaction
rolls back its own column addition if it encounters NULL values.

Check the existing rows before migrating:

```sql
SELECT id, booking_id, booking_line_id, unit_index
FROM public.tickets
WHERE booking_line_id IS NULL OR unit_index IS NULL
ORDER BY booking_id, booking_line_id, issued_at, id;
```

For each ticket, recover the original Booking line ID from Booking's records
or a reliable historical event. The ID must identify the *persisted* line; do
not create a new random ID for each ticket. Assign `unit_index` values 1..N
within each `(booking_id, booking_line_id)` group. If the original line cannot
be identified, stop and resolve it with Booking before applying the constraint.
After reviewing the mappings, fill in missing values in a separate transaction.
For example, for two existing tickets of the same line:

```sql
BEGIN;
UPDATE public.tickets SET booking_line_id = '<original-booking-line-uuid>', unit_index = 1
WHERE id = '<first-ticket-uuid>' AND booking_id = '<booking-uuid>';
UPDATE public.tickets SET booking_line_id = '<original-booking-line-uuid>', unit_index = 2
WHERE id = '<second-ticket-uuid>' AND booking_id = '<booking-uuid>';
COMMIT;
```

Before running `001_ticket_booking_unit.sql`, confirm there are no NULLs and
no repeated `(booking_id, booking_line_id, unit_index)` combinations:

```sql
SELECT booking_id, booking_line_id, unit_index, count(*)
FROM public.tickets
GROUP BY booking_id, booking_line_id, unit_index
HAVING count(*) > 1;
```

After running `apply.sql` on a new or existing database, verify the required
named constraint:

```sql
SELECT conname, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE conrelid = 'public.tickets'::regclass
  AND conname = 'uk_ticket_booking_line_unit';
```

The query must return one `UNIQUE (booking_id, booking_line_id, unit_index)`
constraint; the native `ON CONFLICT ON CONSTRAINT` insertion depends on it.
# TicketIssued : préparation de l'outbox

Le contrat `TicketIssued` reste à confirmer avec l'équipe. La migration ne crée
aucun événement pour les billets existants.

Le relais reste désactivé par défaut. Une fois le topic et le contrat validés, définir
`ticket.outbox.enabled=true` et `ticket.outbox.topic` dans la configuration d'exécution.
Un événement est enregistré dans la même transaction que chaque nouveau billet. Le relais
marque l'envoi après confirmation Kafka. Une panne entre confirmation et mise à jour peut
entraîner une republication : le consommateur doit dédupliquer par `eventId`.

Le relais traite jusqu'à 20 lignes à chaque passage, avec une transaction par ligne.
Un échec temporaire augmente le délai de reprise de la ligne jusqu'à cinq minutes.
Les erreurs permanentes propres au message (taille ou sérialisation) renseignent
`failed_at` et laissent le reste de la file avancer. Surveillez les lignes où
`failed_at IS NOT NULL`. Après correction de la cause, relancez uniquement la ligne
concernée en vidant `failed_at`, en remettant `attempts` à zéro et en positionnant
`next_attempt_at` à l'heure courante. Conservez le même `eventId`.
