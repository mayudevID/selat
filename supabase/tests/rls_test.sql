begin;
select plan(34);

insert into public.manufacturers(id,name,slug,is_active)
values ('13000000-0000-4000-8000-000000000001','Inactive RLS Fixture','inactive-rls-fixture',false);
insert into public.cars(id,manufacturer_id,name,slug,vehicle_type,seating_capacity,daily_rate,is_active)
values ('33000000-0000-4000-8000-000000000001','13000000-0000-4000-8000-000000000001',
  'Hidden Parent Car','hidden-parent-car','mpv',5,100000,true);

insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at) values
 ('51000000-0000-4000-8000-000000000001','authenticated','authenticated','rls-a@selat.invalid','',now(),now(),now()),
 ('51000000-0000-4000-8000-000000000002','authenticated','authenticated','rls-b@selat.invalid','',now(),now(),now());
insert into public.profiles(id,full_name) values
 ('51000000-0000-4000-8000-000000000001','User A'),
 ('51000000-0000-4000-8000-000000000002','User B')
on conflict (id) do update set full_name=excluded.full_name;
insert into public.bookings(id,booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status) values
 ('61000000-0000-4000-8000-000000000001','RLS-BOOKING-A','51000000-0000-4000-8000-000000000001','40000000-0000-4000-8000-000000000001','2032-01-01 10:00+07','2032-01-02 10:00+07',1,450000,450000,450000,'confirmed'),
 ('61000000-0000-4000-8000-000000000002','RLS-BOOKING-B','51000000-0000-4000-8000-000000000002','40000000-0000-4000-8000-000000000002','2032-01-01 10:00+07','2032-01-02 10:00+07',1,450000,450000,450000,'confirmed');
insert into public.payments(id,booking_id,provider,provider_transaction_id,amount,status) values
 ('62000000-0000-4000-8000-000000000001','61000000-0000-4000-8000-000000000001','fixture','rls-payment-a',450000,'pending'),
 ('62000000-0000-4000-8000-000000000002','61000000-0000-4000-8000-000000000002','fixture','rls-payment-b',450000,'pending');
insert into public.car_images(id,car_id,storage_path,sort_order,is_primary,is_published) values
 ('63000000-0000-4000-8000-000000000001','30000000-0000-4000-8000-000000000001','rls-fixture/avanza.webp',0,false,true),
 ('63000000-0000-4000-8000-000000000002','30000000-0000-4000-8000-000000000001','rls-fixture/unpublished.webp',1,false,false);

set local role authenticated;
select set_config('request.jwt.claim.sub','51000000-0000-4000-8000-000000000001',true);
select is((select count(*)::integer from public.profiles),1,'User A sees only one profile');
select is((select full_name from public.profiles where id='51000000-0000-4000-8000-000000000001'),'User A','User A reads own profile');
select is((select count(*)::integer from public.profiles where id='51000000-0000-4000-8000-000000000002'),0,'User A cannot read User B profile');
select lives_ok($test$
  do $do$
  declare affected integer;
  begin
    update public.profiles set full_name='User A updated' where id='51000000-0000-4000-8000-000000000001';
    get diagnostics affected = row_count;
    if affected <> 1 then raise exception 'own profile update affected % rows', affected; end if;
  end
  $do$;
  $test$,'User A can update an allowed field on own profile');
select lives_ok($test$
  do $do$
  declare affected integer;
  begin
    update public.profiles set full_name='Changed by A' where id='51000000-0000-4000-8000-000000000002';
    get diagnostics affected = row_count;
    if affected <> 0 then raise exception 'cross-user profile update affected % rows', affected; end if;
  end
  $do$;
  $test$,'User A cannot update User B profile');
select lives_ok($test$
  do $do$
  declare affected integer;
  begin
    update public.profiles set avatar_path='51000000-0000-4000-8000-000000000002/attacker.webp'
      where id='51000000-0000-4000-8000-000000000002';
    get diagnostics affected = row_count;
    if affected <> 0 then raise exception 'cross-user avatar update affected % rows', affected; end if;
  end
  $do$;
  $test$,'User A cannot update User B avatar path');
select throws_ok($$update public.profiles set id='51000000-0000-4000-8000-000000000002' where id='51000000-0000-4000-8000-000000000001'$$,'42501',null,'profile ownership column cannot be updated');
select throws_ok($$select count(*) from public.car_units$$,'42501',null,'authenticated cannot query internal units');
select is((select count(*)::integer from public.bookings where id='61000000-0000-4000-8000-000000000001'),1,'User A reads own booking');
select is((select count(*)::integer from public.bookings where id='61000000-0000-4000-8000-000000000002'),0,'User A cannot read User B booking');
select throws_ok($$update public.bookings set status='cancelled' where id='61000000-0000-4000-8000-000000000001'$$,'42501',null,'client cannot change booking status');
select throws_ok($$update public.cars set daily_rate=1 where id='30000000-0000-4000-8000-000000000001'$$,'42501',null,'authenticated client cannot change car price');
select throws_ok($$insert into public.car_images(car_id,storage_path) values ('30000000-0000-4000-8000-000000000001','rls-fixture/new.webp')$$,'42501',null,'client cannot insert catalog image metadata');
select throws_ok($$update public.car_images set is_published=false where id='63000000-0000-4000-8000-000000000001'$$,'42501',null,'client cannot update catalog image metadata');
select throws_ok($$delete from public.car_images where id='63000000-0000-4000-8000-000000000001'$$,'42501',null,'client cannot delete catalog image metadata');
select is((select count(*)::integer from public.payments where id='62000000-0000-4000-8000-000000000001'),1,'User A reads payment for own booking');
select is((select count(*)::integer from public.payments where id='62000000-0000-4000-8000-000000000002'),0,'User A cannot read User B payment');
select throws_ok($$update public.payments set amount=1,status='succeeded' where id='62000000-0000-4000-8000-000000000001'$$,'42501',null,'client cannot change payment amount or status');
select throws_ok($$insert into public.bookings(booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount)
  values ('RLS-DIRECT','51000000-0000-4000-8000-000000000001','40000000-0000-4000-8000-000000000001',now(),now()+interval '1 day',1,1,1,1)$$,'42501',null,'client cannot create booking directly');
select throws_ok($$insert into public.payments(booking_id,provider,amount) values ('61000000-0000-4000-8000-000000000001','test',1)$$,'42501',null,'client cannot create payment directly');

select set_config('request.jwt.claim.sub','51000000-0000-4000-8000-000000000002',true);
select is((select full_name from public.profiles where id='51000000-0000-4000-8000-000000000002'),'User B','User B reads own profile');
select is((select count(*)::integer from public.profiles where id='51000000-0000-4000-8000-000000000001'),0,'User B cannot read User A profile');
select is((select count(*)::integer from public.payments where id='62000000-0000-4000-8000-000000000002'),1,'User B reads payment for own booking');
select is((select count(*)::integer from public.payments where id='62000000-0000-4000-8000-000000000001'),0,'User B cannot read User A payment');
select is((select count(*)::integer from public.bookings where id='61000000-0000-4000-8000-000000000002'),1,'User B reads own booking');
select is((select count(*)::integer from public.bookings where id='61000000-0000-4000-8000-000000000001'),0,'User B cannot read User A booking');

set local role anon;
select set_config('request.jwt.claim.sub','',true);
select throws_ok($$select * from public.profiles$$,'42501',null,'anonymous cannot read profiles');
select is((select count(*)::integer from public.cars where id='30000000-0000-4000-8000-000000000001'),1,'anonymous can read active catalog car');
select is((select count(*)::integer from public.cars where id='30000000-0000-4000-8000-000000000008'),0,'anonymous cannot read inactive catalog car');
select is((select count(*)::integer from public.manufacturers where id='10000000-0000-4000-8000-000000000006'),0,'inactive manufacturer is hidden from anonymous catalog reads');
select is((select count(*)::integer from public.cars where id='30000000-0000-4000-8000-000000000009'),0,'active car with inactive seeded manufacturer is hidden');
select is((select count(*)::integer from public.cars where id='33000000-0000-4000-8000-000000000001'),0,'active car with inactive test manufacturer is hidden');
select is((select count(*)::integer from public.car_images where id='63000000-0000-4000-8000-000000000001'),1,'published image metadata is visible');
select is((select count(*)::integer from public.car_images where id='63000000-0000-4000-8000-000000000002'),0,'unpublished image metadata is hidden');
reset role;
select * from finish();
rollback;
