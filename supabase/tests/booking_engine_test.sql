begin;
select plan(19);

insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at) values
 ('53000000-0000-4000-8000-000000000001','authenticated','authenticated','booking-engine-a@selat.invalid','',now(),now(),now()),
 ('53000000-0000-4000-8000-000000000002','authenticated','authenticated','booking-engine-b@selat.invalid','',now(),now(),now());

select set_config('selat.test.pickup', date_trunc('second', clock_timestamp() + interval '10 days')::text, true);
set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000001',true);

select ok((select count(*) > 0 from public.get_eligible_rental_locations('30000000-0000-4000-8000-000000000001')),
  'eligible locations expose at least one active inventory location');
select is((select rental_days from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours'
)), 2, '25 elapsed hours bill as two days');
select is((select rental_amount from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours'
)), 900000::bigint, 'quote uses integer daily rate and server calculation');
select ok((select is_available from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours'
)), 'initial availability reports active physical inventory');

reset role;
update public.rental_locations set latitude = null, longitude = null
where id = '20000000-0000-4000-8000-000000000001';
update public.car_images set is_published = false
where car_id = '30000000-0000-4000-8000-000000000001';
set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000001',true);
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours',
  'pg-engine-a',900000
)->>'ok'), 'true', 'authenticated user creates a server-priced pending booking');
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours',
  'pg-engine-a',900000
)->>'replayed'), 'true', 'same-key retry returns the original booking');
reset role;
update public.rental_locations set latitude = -6.2, longitude = 106.8
where id = '20000000-0000-4000-8000-000000000001';
insert into public.car_images(car_id,storage_path,image_type,sort_order,is_primary,is_published)
values ('30000000-0000-4000-8000-000000000001','phase6a-test/image-added-after-booking.webp','gallery',999,false,true);
set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000001',true);
select ok((select location_latitude is null from public.get_booking_details(
  (select booking_id from public.get_my_bookings() limit 1))),
  'new booking preserves a null coordinate snapshot after catalog coordinates are added');
select ok((select primary_image_reference is null from public.get_booking_details(
  (select booking_id from public.get_my_bookings() limit 1))),
  'new booking preserves a null image snapshot after a catalog image is added');
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '26 hours',
  'pg-engine-a',900000
)->>'code'), 'IDEMPOTENCY_CONFLICT', 'same key with changed period is rejected');
select is((select available_unit_count from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours'
)), 1::bigint, 'pending reservation reduces available count by one');

select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000002',true);
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours',
  'pg-engine-a',900000
)->>'ok'), 'true', 'idempotency key is isolated by authenticated user');
select ok(not (select is_available from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours'
)), 'two pending bookings occupy both seeded units');
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours',
  'pg-engine-c',900000
)->>'code'), 'NO_AVAILABLE_UNIT', 'a third overlapping request receives a business error');
select ok((select is_available from public.check_vehicle_availability(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours',
  current_setting('selat.test.pickup')::timestamptz + interval '26 hours'
)), 'adjacent half-open rental periods are available');

select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000001',true);
select is((select count(*)::integer from public.get_my_bookings()), 1, 'history returns only the owner booking');
select throws_ok('select * from public.get_booking_details(null::uuid)',
  'P6A14', 'BOOKING_NOT_FOUND', 'null booking identifier cannot fall back to the latest owned booking');
select is((public.cancel_booking((select booking_id from public.get_my_bookings() limit 1))->>'ok'),
  'true', 'owner can cancel a valid pending reservation');
select is((public.cancel_booking((select booking_id from public.get_my_bookings() limit 1))->>'replayed'),
  'true', 'repeated cancellation returns the already-cancelled booking');
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours',
  'pg-engine-a',900000
)->'booking'->>'status'), 'cancelled', 'terminal idempotent replay does not create another booking');

select * from finish();
rollback;

