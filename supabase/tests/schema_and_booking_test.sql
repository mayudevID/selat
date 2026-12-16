begin;
select plan(23);

select has_table('public', 'profiles', 'profiles table exists');
select has_table('public', 'manufacturers', 'manufacturers table exists');
select has_table('public', 'rental_locations', 'rental locations table exists');
select has_table('public', 'cars', 'cars table exists');
select has_table('public', 'car_units', 'car units table exists');
select has_table('public', 'car_images', 'car images table exists');
select has_table('public', 'bookings', 'bookings table exists');
select has_table('public', 'payments', 'payments table exists');

select ok((select relrowsecurity from pg_class where oid='public.profiles'::regclass), 'profiles RLS enabled');
select ok((select relrowsecurity from pg_class where oid='public.manufacturers'::regclass), 'manufacturers RLS enabled');
select ok((select relrowsecurity from pg_class where oid='public.rental_locations'::regclass), 'locations RLS enabled');
select ok((select relrowsecurity from pg_class where oid='public.cars'::regclass), 'cars RLS enabled');
select ok((select relrowsecurity from pg_class where oid='public.car_units'::regclass), 'car units RLS enabled');
select ok((select relrowsecurity from pg_class where oid='public.car_images'::regclass), 'car images RLS enabled');
select ok((select relrowsecurity from pg_class where oid='public.bookings'::regclass), 'bookings RLS enabled');
select ok((select relrowsecurity from pg_class where oid='public.payments'::regclass), 'payments RLS enabled');

select ok(not has_table_privilege('authenticated', 'public.car_units', 'select'), 'authenticated cannot select internal car units');
select ok(not has_table_privilege('authenticated', 'public.bookings', 'insert'), 'authenticated cannot directly create bookings');
select ok(not has_table_privilege('authenticated', 'public.payments', 'insert'), 'authenticated cannot directly create payments');
select ok(not has_table_privilege('anon', 'public.profiles', 'select'), 'anonymous cannot select profiles');
select ok(has_column_privilege('authenticated', 'public.payments', 'amount', 'select'), 'payment owner can read amount');
select ok(not has_column_privilege('authenticated', 'public.payments', 'provider_transaction_id', 'select'), 'payment provider transaction ID is not exposed');

select throws_ok(
  $$insert into public.cars(manufacturer_id,name,slug,vehicle_type,seating_capacity,daily_rate)
    values ('10000000-0000-4000-8000-000000000001','Bad','bad-fixture','mpv',7,-1)$$,
  '23514', null, 'negative car price is rejected'
);

select * from finish();
rollback;
