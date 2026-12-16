begin;
select plan(2);

insert into auth.users (
  id, aud, role, email, encrypted_password, email_confirmed_at,
  raw_user_meta_data, created_at, updated_at
) values (
  '53000000-0000-4000-8000-000000000001', 'authenticated', 'authenticated',
  'profile-trigger@selat.invalid', '', now(), '{"full_name":"New Selat User"}', now(), now()
), (
  '53000000-0000-4000-8000-000000000002', 'authenticated', 'authenticated',
  'profile-trigger-invalid@selat.invalid', '', now(), '{"full_name":"   "}', now(), now()
);

select is(
  (select full_name from public.profiles where id = '53000000-0000-4000-8000-000000000001'),
  'New Selat User',
  'Auth trigger stores bounded display metadata for profile completion'
);
select is(
  (select full_name from public.profiles where id = '53000000-0000-4000-8000-000000000002'),
  null::text,
  'Auth trigger ignores blank display metadata'
);

select * from finish();
rollback;
