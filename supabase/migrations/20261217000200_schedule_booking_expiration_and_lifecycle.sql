-- Phase 6C: schedule the existing bounded expiry worker and expose a
-- read-only, owner-scoped lifecycle snapshot with an authoritative clock.
-- Existing create/cancel/expiry transaction semantics remain unchanged.
create extension if not exists pg_cron with schema pg_catalog;
grant usage on schema cron to postgres;
grant all privileges on all tables in schema cron to postgres;
revoke usage on schema cron from public, anon, authenticated, service_role;

-- Named jobs are upserted by pg_cron. Only the database owner schedules this
-- job; no client credentials, HTTP call, or privileged Android API is needed.
select cron.schedule(
  'selat-expire-pending-bookings',
  '* * * * *',
  'select public.expire_pending_bookings(500);'
);

-- Keep cron observability bounded without deleting other jobs' history.
select cron.schedule(
  'selat-booking-cron-log-retention',
  '17 3 * * *',
  'delete from cron.job_run_details where end_time < now() - interval ''14 days'' and jobid in (select jobid from cron.job where jobname in (''selat-expire-pending-bookings'', ''selat-booking-cron-log-retention''));'
);

create or replace function public.get_booking_lifecycle(p_booking_ids uuid[])
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_rows jsonb;
  v_evaluated_at timestamptz;
begin
  if v_user_id is null then
    raise exception using errcode = 'P6A01', message = 'AUTHENTICATION_REQUIRED';
  end if;
  if not exists (select 1 from public.profiles p where p.id = v_user_id) then
    raise exception using errcode = 'P6A02', message = 'PROFILE_REQUIRED';
  end if;
  -- Android can load at most 51 pages of 20 records with the existing offset contract.
  if p_booking_ids is null or pg_catalog.cardinality(p_booking_ids) not between 1 and 1020
      or pg_catalog.array_ndims(p_booking_ids) <> 1 then
    raise exception using errcode = 'P6C01', message = 'INVALID_LIFECYCLE_REQUEST';
  end if;
  if pg_catalog.array_position(p_booking_ids, null::uuid) is not null then
    raise exception using errcode = 'P6C01', message = 'INVALID_LIFECYCLE_REQUEST';
  end if;

  -- Read the persisted status only; a due hold is NOT reported as expired
  -- until the trusted worker or existing transactional operation commits.
  v_evaluated_at := pg_catalog.clock_timestamp();
  select coalesce(pg_catalog.jsonb_agg(pg_catalog.jsonb_build_object(
    'booking_id', b.id, 'status', b.status, 'expires_at', b.expires_at
  ) order by b.id), '[]'::jsonb)
  into v_rows
  from public.bookings b
  where b.user_id = v_user_id and b.id = any(p_booking_ids);

  -- Missing IDs and cross-owner IDs are indistinguishable.
  return pg_catalog.jsonb_build_object('evaluated_at', v_evaluated_at, 'bookings', v_rows);
end;
$$;
alter function public.get_booking_lifecycle(uuid[]) owner to postgres;
revoke all on function public.get_booking_lifecycle(uuid[]) from public, anon, authenticated, service_role;
grant execute on function public.get_booking_lifecycle(uuid[]) to authenticated;
