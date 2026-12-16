-- Preserve the user's requested display name while Auth requires email confirmation.
-- raw_user_meta_data is presentation data only and is never used for authorization.
create or replace function public.create_profile_for_auth_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  requested_name text := btrim(coalesce(new.raw_user_meta_data ->> 'full_name', ''));
begin
  if length(requested_name) not between 1 and 200 then
    requested_name := null;
  end if;

  insert into public.profiles (id, full_name) values (new.id, requested_name)
  on conflict (id) do nothing;
  return new;
end;
$$;
revoke all on function public.create_profile_for_auth_user() from public, anon, authenticated;
