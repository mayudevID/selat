begin;
select plan(12);

insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at) values
 ('53000000-0000-4000-8000-000000000003','authenticated','authenticated','booking-life-a@selat.invalid','',now(),now(),now()),
 ('53000000-0000-4000-8000-000000000004','authenticated','authenticated','booking-life-b@selat.invalid','',now(),now(),now());
select set_config('selat.test.pickup', date_trunc('second', clock_timestamp() + interval '35 days')::text, true);

set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000003',true);
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day',
  'pg-life-expiring',450000
)->>'ok'), 'true', 'owner creates pending booking for expiration test');
select throws_ok($$select public.expire_pending_bookings(100)$$,'42501',null,
  'authenticated role cannot execute global expiration operation');

reset role;
update public.bookings set expires_at = clock_timestamp() - interval '1 second'
where user_id = '53000000-0000-4000-8000-000000000003' and idempotency_key = 'pg-life-expiring';
set local role service_role;
select is(public.expire_pending_bookings(100), 1, 'trusted bounded expiration transitions the due pending row');
select is(public.expire_pending_bookings(100), 0, 'repeated expiration is idempotent');

reset role;
set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000003',true);
select is((select status from public.get_my_bookings() where booking_number like 'SLT-%' limit 1),
  'expired', 'owner history exposes the expired status');
select is((public.create_booking(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 day',
  'pg-life-reallocation',450000
)->>'ok'), 'true', 'expired reservation no longer blocks its period');
select is((public.cancel_booking((select booking_id from public.get_my_bookings()
  where status = 'pending_payment' limit 1))->>'ok'), 'true', 'valid pending reservation can be cancelled');
select is((public.cancel_booking((select booking_id from public.get_my_bookings()
  where status = 'cancelled' limit 1))->>'replayed'), 'true', 'repeated cancellation is idempotent');

reset role;
update public.bookings set status = 'confirmed', expires_at = clock_timestamp() - interval '1 second'
where user_id = '53000000-0000-4000-8000-000000000003' and idempotency_key = 'pg-life-reallocation';
select set_config('selat.test.booking_id', (
  select id::text from public.bookings
  where user_id = '53000000-0000-4000-8000-000000000003' and idempotency_key = 'pg-life-reallocation'
), true);
set local role service_role;
select is(public.expire_pending_bookings(100), 0, 'expiration never changes a confirmed booking');
reset role;

set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000003',true);
select is((public.cancel_booking((select booking_id from public.get_my_bookings()
  where status = 'confirmed' limit 1))->>'code'), 'INVALID_BOOKING_STATUS',
  'customer cancellation cannot change a confirmed booking');
select throws_ok($$update public.bookings set status = 'cancelled' where user_id = '53000000-0000-4000-8000-000000000003'$$,
  '42501', null, 'authenticated clients cannot update lifecycle status directly');
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000004',true);
select is((public.cancel_booking(current_setting('selat.test.booking_id')::uuid)->>'code'),
  'BOOKING_NOT_FOUND', 'another customer cannot cancel or discover the booking');

select * from finish();
rollback;

