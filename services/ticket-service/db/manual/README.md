# Manual database change

## Ticket control codes

On an existing Ticket database, apply `003_ticket_control_code.sql` before running
the updated service. The first authorized detail request fills in the encrypted code
for an older ticket. New tickets receive their code at issuance.

Set `TICKET_CONTROL_CODE_KEY` at runtime to a Base64 encoded random 32-byte key,
stored outside Git. Keep the same key for all instances and restarts that use
the same database. Stored ciphertext identifies this key as `v1`. Changing the
key requires migrating existing ciphertext first.

Apply `004_ticket_control_code_fingerprint.sql` before starting the version that
exposes ticket verification. On startup, it indexes codes already stored as
ciphertext without changing the original codes or ticket identifiers.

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

On a new database, start Ticket with `spring.jpa.hibernate.ddl-auto=update`.
Verify that Hibernate created the required named constraint (and repeat this
check after migrating an existing database):

```sql
SELECT conname, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE conrelid = 'public.tickets'::regclass
  AND conname = 'uk_ticket_booking_line_unit';
```

The query must return one `UNIQUE (booking_id, booking_line_id, unit_index)`
constraint; the native `ON CONFLICT ON CONSTRAINT` insertion depends on it.
# TicketIssued : préparation de l'outbox

Le contrat `TicketIssued` est une proposition à confirmer avec l'équipe. Avant de lancer
le service avec cette modification, appliquer `002_ticket_outbox.sql` à la base Ticket.
La migration ne modifie pas les billets existants ; elle ne crée pas d'événement pour eux.

Le relais reste désactivé par défaut. Une fois le topic et le contrat validés, définir
`ticket.outbox.enabled=true` et `ticket.outbox.topic` dans la configuration d'exécution.
Un événement est enregistré dans la même transaction que chaque nouveau billet. Le relais
marque l'envoi après confirmation Kafka. Une panne entre confirmation et mise à jour peut
entraîner une republication : le consommateur doit dédupliquer par `eventId`.
