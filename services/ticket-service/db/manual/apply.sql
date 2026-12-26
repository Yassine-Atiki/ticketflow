\set ON_ERROR_STOP on
\ir 000_ticket_schema.sql
\ir 001_ticket_booking_unit.sql
\ir 002_ticket_outbox.sql
\ir 003_ticket_control_code.sql
\ir 004_ticket_control_code_fingerprint.sql
\ir 005_ticket_outbox_retry.sql
\ir 006_ticket_verification_limit.sql
\ir 007_ticket_check_in.sql
\ir 008_ticket_check_in_audit.sql
\ir 009_ticket_booking_state.sql

GRANT USAGE ON SCHEMA public TO :"ticket_role";
GRANT SELECT, INSERT, UPDATE ON public.tickets, public.ticket_outbox TO :"ticket_role";
GRANT SELECT, INSERT, UPDATE ON public.ticket_verification_limit TO :"ticket_role";
GRANT INSERT ON public.ticket_check_in_audit TO :"ticket_role";
GRANT SELECT, INSERT, UPDATE ON public.ticket_booking_state TO :"ticket_role";
