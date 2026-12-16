begin;
select plan(11);
insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at)
values ('53000000-0000-4000-8000-000000000006','authenticated','authenticated',
  'booking-availability@selat.invalid','',now(),now(),now());
select set_config('selat.test.pickup', date_trunc('second', clock_timestamp() + interval '10 days')::text, true);

insert into public.bookings (
  booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,
  daily_rate_snapshot,rental_amount,total_amount,status,created_at,updated_at
) values
 ('PG-AVAIL-CONFIRMED','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day',1,1,1,1,'confirmed',now(),now()),
 ('PG-AVAIL-PROGRESS','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000002',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day',1,1,1,1,'in_progress',now(),now());

set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000006',true);
select is((select available_unit_count from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day'
)), 0::bigint, 'confirmed and in-progress overlaps block both active units');

reset role;
insert into public.bookings (
  booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,
  daily_rate_snapshot,rental_amount,total_amount,status,created_at,updated_at
) values
 ('PG-AVAIL-CANCELLED','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '2 days',
  current_setting('selat.test.pickup')::timestamptz + interval '3 days',1,1,1,1,'cancelled',now(),now()),
 ('PG-AVAIL-EXPIRED','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000002',
  current_setting('selat.test.pickup')::timestamptz + interval '2 days',
  current_setting('selat.test.pickup')::timestamptz + interval '3 days',1,1,1,1,'expired',now(),now()),
 ('PG-AVAIL-COMPLETED','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '4 days',
  current_setting('selat.test.pickup')::timestamptz + interval '5 days',1,1,1,1,'completed',now(),now()),
 ('PG-AVAIL-STALE-PENDING','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000002',
  current_setting('selat.test.pickup')::timestamptz + interval '4 days',
  current_setting('selat.test.pickup')::timestamptz + interval '5 days',1,1,1,1,'pending_payment',
  now() - interval '1 day',now() - interval '1 day'),
 ('PG-AVAIL-LIVE-PENDING','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '6 days',
  current_setting('selat.test.pickup')::timestamptz + interval '7 days',1,1,1,1,'pending_payment',
  now(),now()),
 ('PG-AVAIL-EXPIRED-PENDING','53000000-0000-4000-8000-000000000006','40000000-0000-4000-8000-000000000002',
  current_setting('selat.test.pickup')::timestamptz + interval '6 days',
  current_setting('selat.test.pickup')::timestamptz + interval '7 days',1,1,1,1,'pending_payment',
  now() - interval '1 day',now() - interval '1 day');

update public.bookings set expires_at = now() - interval '1 second'
where booking_number in ('PG-AVAIL-STALE-PENDING','PG-AVAIL-EXPIRED-PENDING');
update public.bookings set expires_at = now() + interval '15 minutes'
where booking_number = 'PG-AVAIL-LIVE-PENDING';

set local role authenticated;
select is((select available_unit_count from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '2 days',
  current_setting('selat.test.pickup')::timestamptz + interval '3 days'
)), 2::bigint, 'cancelled and expired bookings do not block availability');
select is((select available_unit_count from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '4 days',
  current_setting('selat.test.pickup')::timestamptz + interval '5 days'
)), 2::bigint, 'completed and expired pending bookings do not block availability');
select is((select available_unit_count from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '6 days',
  current_setting('selat.test.pickup')::timestamptz + interval '7 days'
)), 1::bigint, 'unexpired pending reservation blocks one unit');
select is((select available_unit_count from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '1 day',
  current_setting('selat.test.pickup')::timestamptz + interval '1 day 1 hour'
)), 2::bigint, 'adjacent interval after return does not overlap');

select is((select available_unit_count from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000002',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day'
)), 1::bigint, 'availability is scoped to the selected rental location');
select throws_ok($$select * from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000003',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day')$$,
  'P6A08', null, 'inactive rental location is rejected');
select throws_ok($$select * from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000008','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day')$$,
  'P6A07', null, 'inactive model is rejected');
select throws_ok($$select * from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000009','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day')$$,
  'P6A07', null, 'model with inactive manufacturer is rejected');
select throws_ok($$select * from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000002','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day')$$,
  'P6A08', null, 'maintenance-only model location is not eligible');
select throws_ok($$select * from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000006','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day')$$,
  'P6A08', null, 'inactive-only units are not eligible inventory');

select * from finish();
rollback;

