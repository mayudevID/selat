begin;
select plan(16);

select is((select count(*)::integer from cron.job where jobname = 'selat-expire-pending-bookings'),
  1, 'one named expiration job is installed');
select ok((select active and schedule = '* * * * *'
  and command = 'select public.expire_pending_bookings(500);'
  and username = 'postgres' and database = current_database()
  from cron.job where jobname = 'selat-expire-pending-bookings'),
  'expiration job runs the bounded worker as postgres every minute');
select ok((select active from cron.job where jobname = 'selat-booking-cron-log-retention'),
  'scoped cron log retention is scheduled');
select ok(not has_schema_privilege('authenticated','cron','usage')
  and not has_schema_privilege('anon','cron','usage')
  and not has_schema_privilege('service_role','cron','usage'),
  'API roles cannot administer cron jobs');
select ok(has_function_privilege('authenticated','public.get_booking_lifecycle(uuid[])','execute'),
  'authenticated customers can read lifecycle snapshots');
select ok(not has_function_privilege('anon','public.get_booking_lifecycle(uuid[])','execute')
  and not has_function_privilege('service_role','public.get_booking_lifecycle(uuid[])','execute'),
  'lifecycle snapshot execute grants are restricted');

insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at) values
 ('53000000-0000-4000-8000-000000000008','authenticated','authenticated','booking-cron-a@selat.invalid','',now(),now(),now()),
 ('53000000-0000-4000-8000-000000000009','authenticated','authenticated','booking-cron-b@selat.invalid','',now(),now(),now());

insert into public.bookings(id,booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,
  daily_rate_snapshot,rental_amount,total_amount,status,created_at,expires_at)
values
 ('54000000-0000-4000-8000-000000000008','PG-CRON-OWNER','53000000-0000-4000-8000-000000000008',
 '40000000-0000-4000-8000-000000000001',now()+interval '20 days',now()+interval '21 days',
  1,450000,450000,450000,'pending_payment',now()-interval '1 hour',now()-interval '1 minute'),
 ('54000000-0000-4000-8000-000000000009','PG-CRON-OTHER','53000000-0000-4000-8000-000000000009',
 '40000000-0000-4000-8000-000000000002',now()+interval '20 days',now()+interval '21 days',
  1,450000,450000,450000,'pending_payment',now(),now()+interval '15 minutes');

set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000008',true);
select is(jsonb_array_length(public.get_booking_lifecycle(array[
  '54000000-0000-4000-8000-000000000008'::uuid,
  '54000000-0000-4000-8000-000000000009'::uuid,
  '54000000-0000-4000-8000-000000000010'::uuid])->'bookings'),1,
  'snapshot omits unknown and cross-owner IDs');
select is(public.get_booking_lifecycle(array['54000000-0000-4000-8000-000000000008'::uuid])
  ->'bookings'->0->>'status','pending_payment','read snapshot does not fabricate expiry');
select ok((public.get_booking_lifecycle(array['54000000-0000-4000-8000-000000000008'::uuid])
  ->>'evaluated_at')::timestamptz >= now(), 'snapshot exposes server evaluation time');
select ok((public.get_booking_lifecycle(array['54000000-0000-4000-8000-000000000008'::uuid])
  ->'bookings'->0) ?& array['booking_id','status','expires_at']
  and not ((public.get_booking_lifecycle(array['54000000-0000-4000-8000-000000000008'::uuid])
  ->'bookings'->0) ?| array['user_id','car_unit_id','total_amount','payment']),
  'snapshot exposes only lifecycle metadata');
select throws_ok('select public.get_booking_lifecycle(null::uuid[])',
  'P6C01','INVALID_LIFECYCLE_REQUEST','null ID array rejected');
select throws_ok('select public.get_booking_lifecycle(array[]::uuid[])',
  'P6C01','INVALID_LIFECYCLE_REQUEST','empty ID array rejected');
select throws_ok('select public.get_booking_lifecycle(array[null::uuid])',
  'P6C01','INVALID_LIFECYCLE_REQUEST','null array member rejected');
select throws_ok('select public.get_booking_lifecycle(array_fill(''54000000-0000-4000-8000-000000000008''::uuid,array[1021]))',
  'P6C01','INVALID_LIFECYCLE_REQUEST','oversized array rejected');
select throws_ok('select public.get_booking_lifecycle(array_fill(''54000000-0000-4000-8000-000000000008''::uuid,array[2,2]))',
  'P6C01','INVALID_LIFECYCLE_REQUEST','multidimensional ID array rejected');

reset role;
set local role service_role;
select public.expire_pending_bookings(500);
reset role;
set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000008',true);
select is(public.get_booking_lifecycle(array['54000000-0000-4000-8000-000000000008'::uuid])
  ->'bookings'->0->>'status','expired','snapshot reflects committed trusted transition');

select * from finish();
rollback;
