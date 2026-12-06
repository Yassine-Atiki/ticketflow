# Manual database change

`001_ticket_booking_unit.sql` updates an existing `public.tickets` table. It is a manual script, not an automatically run Flyway migration. Coordinate the migration mechanism with the team before shared deployment.

Review and back up the target database before running the script with a PostgreSQL client configured to stop on errors. An existing `tickets` table is required. Rows with missing line or unit values and duplicate business keys must be resolved before the script can finish; it deliberately does not invent values for existing tickets. The script uses a transaction and can be applied again if the schema already matches.

For example, after reviewing the file and connecting to the intended database:

```powershell
psql -v ON_ERROR_STOP=1 -d ticket_db -f services/ticket-service/db/manual/001_ticket_booking_unit.sql
```
