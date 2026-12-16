begin;
select plan(19);

insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at)
values ('53000000-0000-4000-8000-000000000007','authenticated','authenticated',
  'booking-profile-missing@selat.invalid','',now(),now(),now());
delete from public.profiles where id = '53000000-0000-4000-8000-000000000007';
set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000007',true);
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  now() + interval '10 days',now() + interval '11 days','missing-profile',null
)->>'code'), 'PROFILE_REQUIRED', 'booking mutation rejects an authenticated identity without profile');
reset role;

select ok(has_function_privilege('authenticated',
  'public.create_booking(uuid,uuid,timestamptz,timestamptz,text,bigint)','execute'),
  'authenticated role can execute booking creation RPC');
select ok(not has_function_privilege('anon',
  'public.create_booking(uuid,uuid,timestamptz,timestamptz,text,bigint)','execute'),
  'anonymous role cannot execute booking creation RPC');
select ok(has_function_privilege('authenticated','public.cancel_booking(uuid)','execute'),
  'authenticated role can execute owner-checked cancellation');
select ok(not has_function_privilege('anon','public.get_booking_quote(uuid,uuid,timestamptz,timestamptz)','execute'),
  'anonymous role cannot execute quote RPC');
select ok(has_function_privilege('authenticated','public.get_my_bookings(integer,integer)','execute'),
  'authenticated role can execute read-only history');
select ok(not has_function_privilege('authenticated','public.expire_pending_bookings(integer)','execute'),
  'authenticated role cannot invoke global expiration');
select ok(not has_function_privilege('anon','public.expire_pending_bookings(integer)','execute'),
  'anonymous role cannot invoke global expiration');
select ok(has_function_privilege('service_role','public.expire_pending_bookings(integer)','execute'),
  'trusted service role can invoke bounded expiration');
select ok(not has_function_privilege('authenticated',
  'public._booking_calculate_quote(uuid,uuid,timestamptz,timestamptz)','execute'),
  'internal pricing helper is not callable by customers');
select ok(not exists (
  select 1
  from pg_catalog.pg_proc as p
  cross join lateral pg_catalog.aclexplode(coalesce(p.proacl, pg_catalog.acldefault('f', p.proowner))) as acl
  where p.oid = 'public.create_booking(uuid,uuid,timestamptz,timestamptz,text,bigint)'::regprocedure
    and acl.grantee = 0 and acl.privilege_type = 'EXECUTE'
), 'booking mutation execution is revoked from PUBLIC');
select ok(not has_table_privilege('authenticated','public.car_units','select'),
  'physical fleet rows remain private');
select ok(not has_table_privilege('authenticated','public.bookings','insert'),
  'customers cannot insert booking table rows directly');
select ok(not has_table_privilege('authenticated','public.bookings','update'),
  'customers cannot update booking table rows directly');
select ok(not has_table_privilege('authenticated','public.bookings','delete'),
  'customers cannot delete booking table rows directly');
select ok(has_column_privilege('authenticated','public.bookings','id','select'),
  'existing own-payment policy retains the minimum booking identifier read');
select ok(not has_column_privilege('authenticated','public.bookings','car_unit_id','select'),
  'physical unit identifiers are not exposed through the booking table');
select ok(not has_column_privilege('authenticated','public.bookings','request_fingerprint','select'),
  'idempotency request snapshots are not directly exposed');
select ok(not exists (
  select 1
  from pg_catalog.pg_proc as p
  join pg_catalog.pg_namespace as n on n.oid = p.pronamespace
  where n.nspname = 'public'
    and p.proname in (
      '_booking_calculate_quote','_booking_available_unit_count','get_eligible_rental_locations',
      'check_vehicle_availability','get_booking_quote','_booking_safe_response','create_booking',
      'cancel_booking','expire_pending_bookings','_booking_read_rows','get_my_bookings','get_booking_details'
    )
    and pg_catalog.pg_get_userbyid(p.proowner) <> 'postgres'
), 'security-definer booking functions have the pinned postgres owner');

select * from finish();
rollback;

