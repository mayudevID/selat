begin;
select plan(8);

insert into auth.users (id, aud, role, email, encrypted_password, email_confirmed_at, created_at, updated_at)
values ('50000000-0000-4000-8000-000000000001','authenticated','authenticated','db-test-a@selat.invalid','',now(),now(),now());
insert into auth.users (id, aud, role, email, encrypted_password, email_confirmed_at, created_at, updated_at)
values ('50000000-0000-4000-8000-000000000002','authenticated','authenticated','db-test-b@selat.invalid','',now(),now(),now());

insert into public.bookings (id,booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status,idempotency_key)
values ('60000000-0000-4000-8000-000000000001','TEST-OVERLAP-A','50000000-0000-4000-8000-000000000001','40000000-0000-4000-8000-000000000001',
  '2030-01-01 10:00+07','2030-01-03 10:00+07',2,450000,900000,900000,'confirmed','idem-a');

select throws_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status)
    values ('TEST-OVERLAP-B','50000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000001',
      '2030-01-02 10:00+07','2030-01-04 10:00+07',2,450000,900000,900000,'confirmed')$$,
  '23P01', null, 'overlapping active booking on same unit is rejected'
);

select lives_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status)
    values ('TEST-BOUNDARY','50000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000001',
      '2030-01-03 10:00+07','2030-01-04 10:00+07',1,450000,450000,450000,'confirmed')$$,
  'half-open periods allow a booking at the previous return time'
);
select lives_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status)
    values ('TEST-OTHER-UNIT','50000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000002',
      '2030-01-02 10:00+07','2030-01-04 10:00+07',2,450000,900000,900000,'confirmed')$$,
  'same period on different physical unit is allowed'
);
select lives_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status)
    values ('TEST-CANCELLED','50000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000001',
      '2030-01-02 10:00+07','2030-01-04 10:00+07',2,450000,900000,900000,'cancelled')$$,
  'cancelled booking does not reserve the unit period'
);
select lives_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status)
    values ('TEST-EXPIRED','50000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000001',
      '2030-01-02 10:00+07','2030-01-04 10:00+07',2,450000,900000,900000,'expired')$$,
  'expired booking does not reserve the unit period'
);
select throws_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status)
    values ('TEST-BAD-PERIOD','50000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000002',
      '2030-01-04 10:00+07','2030-01-04 10:00+07',1,450000,450000,450000,'cancelled')$$,
  '23514', null, 'empty rental period is rejected'
);
select throws_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status,idempotency_key)
    values ('TEST-IDEM-DUP','50000000-0000-4000-8000-000000000001','40000000-0000-4000-8000-000000000002',
      '2030-02-01 10:00+07','2030-02-02 10:00+07',1,450000,450000,450000,'cancelled','idem-a')$$,
  '23505', null, 'idempotency key is unique within user scope'
);
select throws_ok(
  $$insert into public.bookings (booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status)
    values ('TEST-NEGATIVE','50000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000002',
      '2030-03-01 10:00+07','2030-03-02 10:00+07',1,-1,-1,-1,'cancelled')$$,
  '23514', null, 'negative booking amounts are rejected'
);

select * from finish();
rollback;
