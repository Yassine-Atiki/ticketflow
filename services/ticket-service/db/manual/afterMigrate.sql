GRANT USAGE ON SCHEMA public TO "${ticket_runtime_role}";
GRANT SELECT, INSERT, UPDATE ON public.tickets, public.ticket_outbox TO "${ticket_runtime_role}";
GRANT SELECT, INSERT, UPDATE ON public.ticket_verification_limit TO "${ticket_runtime_role}";
GRANT INSERT ON public.ticket_check_in_audit TO "${ticket_runtime_role}";
GRANT SELECT, INSERT, UPDATE ON public.ticket_booking_state TO "${ticket_runtime_role}";
