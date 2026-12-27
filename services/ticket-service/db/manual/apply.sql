\set ON_ERROR_STOP on
BEGIN;
\ir V0_1__ticket_schema.sql
\ir V001__ticket_booking_unit.sql
\ir V002__ticket_outbox.sql
\ir V003__ticket_control_code.sql
\ir V004__ticket_control_code_fingerprint.sql
\ir V005__ticket_outbox_retry.sql
\ir V006__ticket_verification_limit.sql
\ir V007__ticket_check_in.sql
\ir V008__ticket_check_in_audit.sql
\ir V009__ticket_booking_state.sql

GRANT USAGE ON SCHEMA public TO :"ticket_role";
GRANT SELECT, INSERT, UPDATE ON public.tickets, public.ticket_outbox TO :"ticket_role";
GRANT SELECT, INSERT, UPDATE ON public.ticket_verification_limit TO :"ticket_role";
GRANT INSERT ON public.ticket_check_in_audit TO :"ticket_role";
GRANT SELECT, INSERT, UPDATE ON public.ticket_booking_state TO :"ticket_role";
COMMIT;
