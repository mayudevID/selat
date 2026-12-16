begin;
select plan(10);
insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at)
values ('53000000-0000-4000-8000-000000000005','authenticated','authenticated',
  'booking-pricing@selat.invalid','',now(),now(),now());
select set_config('selat.test.pickup', date_trunc('second', clock_timestamp() + interval '10 days')::text, true);
set local role authenticated;
select set_config('request.jwt.claim.sub','53000000-0000-4000-8000-000000000005',true);

select is((select rental_days from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '1 hour'
)), 1, 'one-hour rental bills one day');
select is((select rental_days from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '24 hours'
)), 1, 'exactly 24 hours bills one day');
select is((select rental_days from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '25 hours'
)), 2, '25 hours rounds up');
select is((select rental_days from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '48 hours'
)), 2, 'exactly 48 hours bills two days');
select is((select rental_days from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '49 hours'
)), 3, '49 hours rounds up to three days');
select throws_ok($$select * from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz)$$,
  'P6A03', null, 'zero-length period is rejected with stable business SQLSTATE');
select throws_ok($$select * from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  clock_timestamp() - interval '1 hour', clock_timestamp() + interval '1 hour')$$,
  'P6A04', null, 'pickup in the past is rejected');
select throws_ok($$select * from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '31 days')$$,
  'P6A05', null, 'duration above the configurable 30-day default is rejected');
select throws_ok($$select * from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  clock_timestamp() + interval '91 days', clock_timestamp() + interval '92 days')$$,
  'P6A06', null, 'pickup beyond the configurable 90-day default is rejected');

reset role;
update public.cars set daily_rate = 9223372036854775807
where id = '30000000-0000-4000-8000-000000000001';
set local role authenticated;
select throws_ok($$select * from public.get_booking_quote(
  '30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001',
  current_setting('selat.test.pickup')::timestamptz,
  current_setting('selat.test.pickup')::timestamptz + interval '48 hours')$$,
  'P6A19', null, 'integer multiplication overflow is rejected before monetary cast');

select * from finish();
rollback;

