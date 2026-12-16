begin;
select plan(17);

insert into auth.users (id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at) values
 ('52000000-0000-4000-8000-000000000001','authenticated','authenticated','storage-a@selat.invalid','',now(),now(),now()),
 ('52000000-0000-4000-8000-000000000002','authenticated','authenticated','storage-b@selat.invalid','',now(),now(),now());
-- These rows represent object metadata only; no image bytes are uploaded.
insert into storage.objects(bucket_id,name) values
 ('avatars','52000000-0000-4000-8000-000000000001/existing.webp'),
 ('avatars','52000000-0000-4000-8000-000000000002/private.webp'),
 ('car-images','fixture-car/published.webp');

select is((select public::text from storage.buckets where id='car-images'),'true','car-images bucket is public');
select is((select public::text from storage.buckets where id='avatars'),'false','avatars bucket is private');
select is((select file_size_limit::bigint from storage.buckets where id='avatars'),2097152::bigint,'avatar cap is 2 MiB');
select ok(exists(select 1 from pg_policies where schemaname='storage' and tablename='objects' and policyname='avatar_read_own'),'avatar read ownership policy exists');
select ok(exists(select 1 from pg_policies where schemaname='storage' and tablename='objects' and policyname='avatar_insert_own'),'avatar upload ownership policy exists');
select ok(not exists(select 1 from pg_policies where schemaname='storage' and tablename='objects' and cmd in ('INSERT','UPDATE','DELETE') and policyname like 'car_images%'),'catalog objects have no client write policy');

set local role authenticated;
select set_config('request.jwt.claim.sub','52000000-0000-4000-8000-000000000001',true);
select is((select count(*)::integer from storage.objects where bucket_id='avatars' and name='52000000-0000-4000-8000-000000000001/existing.webp'),1,'User A can read own avatar metadata');
select is((select count(*)::integer from storage.objects where bucket_id='avatars' and name='52000000-0000-4000-8000-000000000002/private.webp'),0,'User A cannot read User B avatar metadata');
select lives_ok($test$
  do $do$
  declare affected integer;
  begin
    delete from storage.objects where bucket_id='avatars' and name='52000000-0000-4000-8000-000000000002/private.webp';
    get diagnostics affected = row_count;
    if affected <> 0 then raise exception 'cross-user avatar delete affected % rows', affected; end if;
  end
  $do$;
  $test$,'User A cannot delete User B avatar');
select throws_ok($$insert into storage.objects(bucket_id,name) values ('avatars','52000000-0000-4000-8000-000000000002/attack.webp')$$,'42501',null,'User A cannot upload to User B path');
select throws_ok($$insert into storage.objects(bucket_id,name) values ('avatars','52000000-0000-4000-8000-000000000001/nested/attack.webp')$$,'42501',null,'avatar path cannot add an extra folder');
select lives_ok($$insert into storage.objects(bucket_id,name) values ('avatars','52000000-0000-4000-8000-000000000001/new.webp')$$,'User A can create own avatar object metadata');
select is((select count(*)::integer from storage.objects where bucket_id='avatars'),2,'User A sees both own avatar object metadata rows');
select lives_ok($test$
  do $do$
  declare affected integer;
  begin
    update storage.objects set metadata='{"mimetype":"image/webp","size":12}'::jsonb
      where bucket_id='avatars' and name='52000000-0000-4000-8000-000000000001/new.webp';
    get diagnostics affected = row_count;
    if affected <> 1 then raise exception 'own avatar update affected % rows', affected; end if;
  end
  $do$;
  $test$,'User A can update own avatar metadata');
select lives_ok($test$
  do $do$
  declare affected integer;
  begin
    delete from storage.objects where bucket_id='avatars' and name='52000000-0000-4000-8000-000000000001/new.webp';
    get diagnostics affected = row_count;
    if affected <> 1 then raise exception 'own avatar delete affected % rows', affected; end if;
  end
  $do$;
  $test$,'User A can delete own avatar metadata');

set local role anon;
select set_config('request.jwt.claim.sub','',true);
select is((select count(*)::integer from storage.objects where bucket_id='avatars'),0,'anonymous cannot read private avatar metadata');
select is((select count(*)::integer from storage.objects where bucket_id='car-images'),1,'anonymous can read public catalog image metadata');
reset role;
select * from finish();
rollback;
