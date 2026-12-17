-- Preserve the existing RPC signature and ownership checks; NULL is not a detail ID.
create or replace function public.get_booking_details(p_booking_id uuid)
returns setof public.booking_read_model
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_row public.booking_read_model;
begin
  if v_user_id is null then
    raise exception using errcode = 'P6A01', message = 'AUTHENTICATION_REQUIRED';
  end if;
  if not exists (select 1 from public.profiles as p where p.id = v_user_id) then
    raise exception using errcode = 'P6A02', message = 'PROFILE_REQUIRED';
  end if;
  if p_booking_id is null then
    raise exception using errcode = 'P6A14', message = 'BOOKING_NOT_FOUND';
  end if;
  select * into v_row from public._booking_read_rows(v_user_id, p_booking_id, 1, 0);
  if not found then
    raise exception using errcode = 'P6A14', message = 'BOOKING_NOT_FOUND';
  end if;
  return next v_row;
end;
$$;

alter function public.get_booking_details(uuid) owner to postgres;
revoke all on function public.get_booking_details(uuid) from public, anon, authenticated, service_role;
grant execute on function public.get_booking_details(uuid) to authenticated;
