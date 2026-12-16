-- Transactional customer booking API. Existing booking rows and the original
-- exclusion/idempotency constraints remain intact.

create table public.booking_policy (
  singleton boolean primary key default true check (singleton),
  max_rental_days smallint not null default 30 check (max_rental_days between 1 and 365),
  max_booking_horizon_days smallint not null default 90 check (max_booking_horizon_days between 1 and 730),
  reservation_hold_minutes smallint not null default 15 check (reservation_hold_minutes between 1 and 1440)
);
insert into public.booking_policy(singleton) values (true);
alter table public.booking_policy enable row level security;
revoke all on public.booking_policy from public, anon, authenticated, service_role;

create sequence public.booking_number_seq;
revoke all on sequence public.booking_number_seq from public, anon, authenticated, service_role;

-- New bookings preserve the customer-visible catalog and location details used
-- for the quote. Legacy rows remain readable through current-catalog fallback.
alter table public.bookings
  add column car_id_snapshot uuid references public.cars(id) on delete restrict,
  add column rental_location_id_snapshot uuid references public.rental_locations(id) on delete restrict,
  add column car_name_snapshot text,
  add column manufacturer_name_snapshot text,
  add column primary_image_path_snapshot text,
  add column location_name_snapshot text,
  add column location_address_snapshot text,
  add column location_city_snapshot text,
  add column location_province_snapshot text,
  add column location_latitude_snapshot double precision,
  add column location_longitude_snapshot double precision,
  add column location_timezone_snapshot text,
  add column request_fingerprint text;

alter table public.bookings
  add constraint bookings_amount_sum_safe
    check (rental_amount <= 9223372036854775807 - additional_amount) not valid,
  add constraint bookings_request_fingerprint_nonempty
    check (request_fingerprint is null or length(request_fingerprint) > 0) not valid;
alter table public.bookings validate constraint bookings_amount_sum_safe;
alter table public.bookings validate constraint bookings_request_fingerprint_nonempty;
create or replace function public._booking_guard_update()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if row(
    new.id, new.booking_number, new.user_id, new.car_unit_id, new.pickup_at, new.return_at,
    new.rental_days, new.daily_rate_snapshot, new.rental_amount, new.additional_amount,
    new.discount_amount, new.total_amount, new.currency, new.idempotency_key,
    new.car_id_snapshot, new.rental_location_id_snapshot, new.car_name_snapshot,
    new.manufacturer_name_snapshot, new.primary_image_path_snapshot, new.location_name_snapshot,
    new.location_address_snapshot, new.location_city_snapshot, new.location_province_snapshot,
    new.location_latitude_snapshot, new.location_longitude_snapshot, new.location_timezone_snapshot,
    new.request_fingerprint, new.created_at
  ) is distinct from row(
    old.id, old.booking_number, old.user_id, old.car_unit_id, old.pickup_at, old.return_at,
    old.rental_days, old.daily_rate_snapshot, old.rental_amount, old.additional_amount,
    old.discount_amount, old.total_amount, old.currency, old.idempotency_key,
    old.car_id_snapshot, old.rental_location_id_snapshot, old.car_name_snapshot,
    old.manufacturer_name_snapshot, old.primary_image_path_snapshot, old.location_name_snapshot,
    old.location_address_snapshot, old.location_city_snapshot, old.location_province_snapshot,
    old.location_latitude_snapshot, old.location_longitude_snapshot, old.location_timezone_snapshot,
    old.request_fingerprint, old.created_at
  ) then
    raise exception using errcode = 'P6A15', message = 'INVALID_BOOKING_STATUS';
  end if;

  if new.status is distinct from old.status and not (
    (old.status = 'pending_payment' and new.status in ('confirmed', 'cancelled', 'expired'))
    or (old.status = 'confirmed' and new.status = 'in_progress')
    or (old.status = 'in_progress' and new.status = 'completed')
  ) then
    raise exception using errcode = 'P6A15', message = 'INVALID_BOOKING_STATUS';
  end if;
  return new;
end;
$$;
revoke all on function public._booking_guard_update() from public, anon, authenticated, service_role;
create trigger bookings_guard_update
  before update on public.bookings
  for each row execute function public._booking_guard_update();

-- Reduce direct booking-table reads to the identifiers needed by the existing
-- payment ownership policy. Customer history/detail is served by safe RPCs.
revoke select on public.bookings from authenticated;
grant select (id, user_id) on public.bookings to authenticated;

create type public.booking_quote_internal as (
  car_id uuid,
  rental_location_id uuid,
  pickup_at timestamptz,
  return_at timestamptz,
  rental_days integer,
  daily_rate bigint,
  rental_amount bigint,
  additional_amount bigint,
  discount_amount bigint,
  total_amount bigint,
  currency text,
  evaluated_at timestamptz,
  location_timezone text,
  car_name_snapshot text,
  manufacturer_name_snapshot text,
  primary_image_path_snapshot text,
  location_name_snapshot text,
  location_address_snapshot text,
  location_city_snapshot text,
  location_province_snapshot text,
  location_latitude_snapshot double precision,
  location_longitude_snapshot double precision
);

create type public.booking_read_model as (
  booking_id uuid,
  booking_number text,
  car_id uuid,
  car_name text,
  manufacturer_name text,
  primary_image_reference text,
  rental_location_id uuid,
  location_name text,
  location_address text,
  location_city text,
  location_province text,
  location_latitude double precision,
  location_longitude double precision,
  location_timezone text,
  pickup_at timestamptz,
  return_at timestamptz,
  rental_days integer,
  daily_rate_snapshot bigint,
  total_amount bigint,
  currency text,
  status text,
  expires_at timestamptz,
  created_at timestamptz
);

create or replace function public._booking_sqlstate_code(p_sqlstate text)
returns text
language sql
immutable
set search_path = ''
as $$
  select case p_sqlstate
    when 'P6A01' then 'AUTHENTICATION_REQUIRED'
    when 'P6A02' then 'PROFILE_REQUIRED'
    when 'P6A03' then 'INVALID_RENTAL_PERIOD'
    when 'P6A04' then 'PICKUP_IN_PAST'
    when 'P6A05' then 'RENTAL_DURATION_EXCEEDED'
    when 'P6A06' then 'BOOKING_HORIZON_EXCEEDED'
    when 'P6A07' then 'CAR_NOT_AVAILABLE'
    when 'P6A08' then 'LOCATION_NOT_AVAILABLE'
    when 'P6A09' then 'NO_AVAILABLE_UNIT'
    when 'P6A10' then 'AVAILABILITY_CHANGED'
    when 'P6A11' then 'PRICE_CHANGED'
    when 'P6A12' then 'INVALID_IDEMPOTENCY_KEY'
    when 'P6A13' then 'IDEMPOTENCY_CONFLICT'
    when 'P6A14' then 'BOOKING_NOT_FOUND'
    when 'P6A15' then 'INVALID_BOOKING_STATUS'
    when 'P6A16' then 'BOOKING_EXPIRED'
    when 'P6A17' then 'BOOKING_CONTENTION'
    when 'P6A18' then 'INVALID_PAGINATION'
    when 'P6A19' then 'PRICE_OVERFLOW'
    when 'P6A20' then 'INVALID_QUOTE_PRECONDITION'
    when 'P6A21' then 'INVALID_EXPIRATION_BATCH'
    else 'BOOKING_INTERNAL_ERROR'
  end
$$;
revoke all on function public._booking_sqlstate_code(text) from public, anon, authenticated, service_role;

create or replace function public._booking_request_fingerprint(
  p_car_id uuid,
  p_rental_location_id uuid,
  p_pickup_at timestamptz,
  p_return_at timestamptz,
  p_expected_total_amount bigint
)
returns text
language sql
immutable
set search_path = ''
as $$
  select coalesce(p_car_id::text, '<null>') || '|' ||
    coalesce(p_rental_location_id::text, '<null>') || '|' ||
    coalesce(pg_catalog.to_char(p_pickup_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), '<null>') || '|' ||
    coalesce(pg_catalog.to_char(p_return_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), '<null>') || '|' ||
    coalesce(p_expected_total_amount::text, '<no-quote-precondition>')
$$;
revoke all on function public._booking_request_fingerprint(uuid, uuid, timestamptz, timestamptz, bigint)
  from public, anon, authenticated, service_role;

create or replace function public._booking_calculate_quote(
  p_car_id uuid,
  p_rental_location_id uuid,
  p_pickup_at timestamptz,
  p_return_at timestamptz
)
returns public.booking_quote_internal
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_now timestamptz := pg_catalog.clock_timestamp();
  v_policy public.booking_policy%rowtype;
  v_rate bigint;
  v_car_name text;
  v_manufacturer_name text;
  v_location public.rental_locations%rowtype;
  v_seconds numeric;
  v_days integer;
  v_amount_numeric numeric;
  v_image_path text;
begin
  select * into v_policy from public.booking_policy where singleton;
  if not found then
    raise exception using errcode = 'P6A99', message = 'BOOKING_INTERNAL_ERROR';
  end if;

  if p_car_id is null or p_rental_location_id is null or p_pickup_at is null or p_return_at is null
     or p_return_at <= p_pickup_at then
    raise exception using errcode = 'P6A03', message = 'INVALID_RENTAL_PERIOD';
  end if;
  if p_pickup_at <= v_now then
    raise exception using errcode = 'P6A04', message = 'PICKUP_IN_PAST';
  end if;
  if p_pickup_at > v_now + pg_catalog.make_interval(
    secs => v_policy.max_booking_horizon_days::double precision * 86400
  ) then
    raise exception using errcode = 'P6A06', message = 'BOOKING_HORIZON_EXCEEDED';
  end if;

  v_seconds := extract(epoch from (p_return_at - p_pickup_at));
  if v_seconds > v_policy.max_rental_days::numeric * 86400 then
    raise exception using errcode = 'P6A05', message = 'RENTAL_DURATION_EXCEEDED';
  end if;
  v_days := greatest(1, pg_catalog.ceil(v_seconds / 86400)::integer);

  select c.daily_rate, c.name, m.name
    into v_rate, v_car_name, v_manufacturer_name
  from public.cars as c
  join public.manufacturers as m on m.id = c.manufacturer_id and m.is_active
  where c.id = p_car_id and c.is_active;
  if not found then
    raise exception using errcode = 'P6A07', message = 'CAR_NOT_AVAILABLE';
  end if;

  select * into v_location
  from public.rental_locations as l
  where l.id = p_rental_location_id and l.is_active;
  if not found or not exists (
    select 1 from pg_catalog.pg_timezone_names as tz where tz.name = v_location.timezone
  ) then
    raise exception using errcode = 'P6A08', message = 'LOCATION_NOT_AVAILABLE';
  end if;
  if not exists (
    select 1 from public.car_units as u
    where u.car_id = p_car_id and u.rental_location_id = p_rental_location_id
      and u.operational_status = 'active'
  ) then
    raise exception using errcode = 'P6A08', message = 'LOCATION_NOT_AVAILABLE';
  end if;

  v_amount_numeric := v_rate::numeric * v_days::numeric;
  if v_amount_numeric > 9223372036854775807::numeric then
    raise exception using errcode = 'P6A19', message = 'PRICE_OVERFLOW';
  end if;

  select ci.storage_path into v_image_path
  from public.car_images as ci
  where ci.car_id = p_car_id and ci.is_published
  order by ci.is_primary desc, ci.sort_order, ci.id
  limit 1;

  return row(
    p_car_id, p_rental_location_id, p_pickup_at, p_return_at, v_days, v_rate,
    v_amount_numeric::bigint, 0::bigint, 0::bigint, v_amount_numeric::bigint,
    'IDR'::text, v_now, v_location.timezone, v_car_name, v_manufacturer_name,
    v_image_path, v_location.name, v_location.address, v_location.city,
    v_location.province, v_location.latitude, v_location.longitude
  )::public.booking_quote_internal;
end;
$$;
revoke all on function public._booking_calculate_quote(uuid, uuid, timestamptz, timestamptz)
  from public, anon, authenticated, service_role;

create or replace function public._booking_available_unit_count(
  p_car_id uuid,
  p_rental_location_id uuid,
  p_pickup_at timestamptz,
  p_return_at timestamptz,
  p_evaluated_at timestamptz
)
returns bigint
language sql
stable
security definer
set search_path = ''
as $$
  select pg_catalog.count(*)::bigint
  from public.car_units as u
  where u.car_id = p_car_id
    and u.rental_location_id = p_rental_location_id
    and u.operational_status = 'active'
    and not exists (
      select 1
      from public.bookings as b
      where b.car_unit_id = u.id
        and (b.status in ('confirmed', 'in_progress')
          or b.status = 'pending_payment'
            and (b.expires_at is null or b.expires_at > p_evaluated_at))
        and pg_catalog.tstzrange(b.pickup_at, b.return_at, '[)') &&
            pg_catalog.tstzrange(p_pickup_at, p_return_at, '[)')
    )
$$;
revoke all on function public._booking_available_unit_count(uuid, uuid, timestamptz, timestamptz, timestamptz)
  from public, anon, authenticated, service_role;

create or replace function public.get_eligible_rental_locations(p_car_id uuid)
returns table (
  location_id uuid,
  name text,
  address text,
  city text,
  province text,
  latitude double precision,
  longitude double precision,
  timezone text
)
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then
    raise exception using errcode = 'P6A01', message = 'AUTHENTICATION_REQUIRED';
  end if;
  if not exists (select 1 from public.profiles as p where p.id = auth.uid()) then
    raise exception using errcode = 'P6A02', message = 'PROFILE_REQUIRED';
  end if;
  if not exists (
    select 1 from public.cars as c
    join public.manufacturers as m on m.id = c.manufacturer_id and m.is_active
    where c.id = p_car_id and c.is_active
  ) then
    raise exception using errcode = 'P6A07', message = 'CAR_NOT_AVAILABLE';
  end if;

  return query
  select distinct l.id, l.name, l.address, l.city, l.province, l.latitude, l.longitude, l.timezone
  from public.rental_locations as l
  join public.car_units as u on u.rental_location_id = l.id and u.operational_status = 'active'
  where l.is_active and u.car_id = p_car_id
    and exists (select 1 from pg_catalog.pg_timezone_names as tz where tz.name = l.timezone)
  order by l.name, l.id;
end;
$$;

create or replace function public.check_vehicle_availability(
  p_car_id uuid,
  p_rental_location_id uuid,
  p_pickup_at timestamptz,
  p_return_at timestamptz
)
returns table (
  car_id uuid,
  rental_location_id uuid,
  pickup_at timestamptz,
  return_at timestamptz,
  is_available boolean,
  available_unit_count bigint,
  evaluated_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_quote public.booking_quote_internal;
  v_count bigint;
begin
  if auth.uid() is null then
    raise exception using errcode = 'P6A01', message = 'AUTHENTICATION_REQUIRED';
  end if;
  if not exists (select 1 from public.profiles as p where p.id = auth.uid()) then
    raise exception using errcode = 'P6A02', message = 'PROFILE_REQUIRED';
  end if;
  v_quote := public._booking_calculate_quote(p_car_id, p_rental_location_id, p_pickup_at, p_return_at);
  v_count := public._booking_available_unit_count(
    p_car_id, p_rental_location_id, p_pickup_at, p_return_at, v_quote.evaluated_at
  );
  return query select v_quote.car_id, v_quote.rental_location_id, v_quote.pickup_at,
    v_quote.return_at, v_count > 0, v_count, v_quote.evaluated_at;
end;
$$;

create or replace function public.get_booking_quote(
  p_car_id uuid,
  p_rental_location_id uuid,
  p_pickup_at timestamptz,
  p_return_at timestamptz
)
returns table (
  car_id uuid,
  rental_location_id uuid,
  pickup_at timestamptz,
  return_at timestamptz,
  rental_days integer,
  daily_rate bigint,
  rental_amount bigint,
  additional_amount bigint,
  discount_amount bigint,
  total_amount bigint,
  currency text,
  is_available boolean,
  evaluated_at timestamptz,
  location_timezone text
)
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_quote public.booking_quote_internal;
  v_count bigint;
begin
  if auth.uid() is null then
    raise exception using errcode = 'P6A01', message = 'AUTHENTICATION_REQUIRED';
  end if;
  if not exists (select 1 from public.profiles as p where p.id = auth.uid()) then
    raise exception using errcode = 'P6A02', message = 'PROFILE_REQUIRED';
  end if;
  v_quote := public._booking_calculate_quote(p_car_id, p_rental_location_id, p_pickup_at, p_return_at);
  v_count := public._booking_available_unit_count(
    p_car_id, p_rental_location_id, p_pickup_at, p_return_at, v_quote.evaluated_at
  );
  return query select v_quote.car_id, v_quote.rental_location_id, v_quote.pickup_at,
    v_quote.return_at, v_quote.rental_days, v_quote.daily_rate, v_quote.rental_amount,
    v_quote.additional_amount, v_quote.discount_amount, v_quote.total_amount,
    v_quote.currency, v_count > 0, v_quote.evaluated_at, v_quote.location_timezone;
end;
$$;

create or replace function public._booking_safe_response(p_booking_id uuid, p_replayed boolean)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
  select pg_catalog.jsonb_build_object(
    'ok', true,
    'replayed', p_replayed,
    'booking', pg_catalog.jsonb_build_object(
      'booking_id', b.id,
      'booking_number', b.booking_number,
      'car_id', coalesce(b.car_id_snapshot, u.car_id),
      'rental_location_id', coalesce(b.rental_location_id_snapshot, u.rental_location_id),
      'pickup_at', b.pickup_at,
      'return_at', b.return_at,
      'rental_days', b.rental_days,
      'daily_rate_snapshot', b.daily_rate_snapshot,
      'rental_amount', b.rental_amount,
      'additional_amount', b.additional_amount,
      'discount_amount', b.discount_amount,
      'total_amount', b.total_amount,
      'currency', b.currency,
      'status', b.status,
      'expires_at', b.expires_at,
      'created_at', b.created_at
    )
  )
  from public.bookings as b
  join public.car_units as u on u.id = b.car_unit_id
  where b.id = p_booking_id
$$;
revoke all on function public._booking_safe_response(uuid, boolean) from public, anon, authenticated, service_role;

create or replace function public.create_booking(
  p_car_id uuid,
  p_rental_location_id uuid,
  p_pickup_at timestamptz,
  p_return_at timestamptz,
  p_idempotency_key text,
  p_expected_total_amount bigint default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_manufacturer_id uuid;
  v_quote public.booking_quote_internal;
  v_existing public.bookings%rowtype;
  v_unit_id uuid;
  v_booking_id uuid;
  v_booking_sequence bigint;
  v_booking_number text;
  v_now timestamptz;
  v_expires_at timestamptz;
  v_fingerprint text;
  v_code text;
  v_message text;
begin
  if v_user_id is null then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'AUTHENTICATION_REQUIRED');
  end if;
  if not exists (select 1 from public.profiles as p where p.id = v_user_id) then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'PROFILE_REQUIRED');
  end if;
  if p_idempotency_key is null or length(pg_catalog.btrim(p_idempotency_key)) = 0
     or length(p_idempotency_key) > 128 or p_idempotency_key <> pg_catalog.btrim(p_idempotency_key) then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'INVALID_IDEMPOTENCY_KEY');
  end if;
  -- Same-user/key calls wait for the transaction owner and then replay or
  -- conflict deterministically. The per-user unique index remains the safeguard.
  perform pg_catalog.pg_advisory_xact_lock(
    pg_catalog.hashtext(v_user_id::text), pg_catalog.hashtext(p_idempotency_key)
  );

  v_fingerprint := public._booking_request_fingerprint(
    p_car_id, p_rental_location_id, p_pickup_at, p_return_at, p_expected_total_amount
  );
  select * into v_existing from public.bookings as b
  where b.user_id = v_user_id and b.idempotency_key = p_idempotency_key;
  if found then
    if v_existing.request_fingerprint is null or v_existing.request_fingerprint <> v_fingerprint then
      return pg_catalog.jsonb_build_object('ok', false, 'code', 'IDEMPOTENCY_CONFLICT');
    end if;
    return public._booking_safe_response(v_existing.id, true);
  end if;
  if p_expected_total_amount is not null and p_expected_total_amount < 0 then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'INVALID_QUOTE_PRECONDITION');
  end if;
  if p_car_id is null or p_rental_location_id is null or p_pickup_at is null
     or p_return_at is null or p_return_at <= p_pickup_at then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'INVALID_RENTAL_PERIOD');
  end if;

  -- Lock catalog rows against a concurrent price/eligibility edit while the
  -- authoritative quote and its immutable snapshots are calculated.
  select c.manufacturer_id into v_manufacturer_id
  from public.cars as c where c.id = p_car_id for share;
  if not found then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'CAR_NOT_AVAILABLE');
  end if;
  perform 1 from public.manufacturers as m
    where m.id = v_manufacturer_id and m.is_active for share;
  if not found then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'CAR_NOT_AVAILABLE');
  end if;
  perform 1 from public.rental_locations as l
    where l.id = p_rental_location_id and l.is_active for share;
  if not found then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'LOCATION_NOT_AVAILABLE');
  end if;

  begin
    v_quote := public._booking_calculate_quote(p_car_id, p_rental_location_id, p_pickup_at, p_return_at);
  exception when sqlstate 'P6A03' or sqlstate 'P6A04' or sqlstate 'P6A05' or sqlstate 'P6A06'
    or sqlstate 'P6A07' or sqlstate 'P6A08' or sqlstate 'P6A19' then
    get stacked diagnostics v_code = returned_sqlstate, v_message = message_text;
    return pg_catalog.jsonb_build_object('ok', false, 'code', public._booking_sqlstate_code(v_code));
  end;

  if p_expected_total_amount is not null and p_expected_total_amount <> v_quote.total_amount then
    return pg_catalog.jsonb_build_object(
      'ok', false, 'code', 'PRICE_CHANGED', 'current_total_amount', v_quote.total_amount,
      'currency', v_quote.currency, 'evaluated_at', v_quote.evaluated_at
    );
  end if;

  -- Coarse per-model serialization keeps cancellation and allocation lock order
  -- deterministic, including if an operator changes a unit's location. It can briefly reject a competing request;
  -- callers may safely retry with the same key. The GiST exclusion constraint
  -- remains the final protection against writers outside this RPC.
  if not pg_catalog.pg_try_advisory_xact_lock(
    pg_catalog.hashtext(p_car_id::text), pg_catalog.hashtext('selat.booking.allocation')
  ) then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_CONTENTION');
  end if;

  v_now := pg_catalog.clock_timestamp();
  update public.bookings as b
  set status = 'expired'
  where b.status = 'pending_payment'
    and b.expires_at is not null and b.expires_at <= v_now
    and b.car_unit_id in (
      select u.id from public.car_units as u
      where u.car_id = p_car_id and u.rental_location_id = p_rental_location_id
        and u.operational_status = 'active'
    )
    and pg_catalog.tstzrange(b.pickup_at, b.return_at, '[)') &&
        pg_catalog.tstzrange(p_pickup_at, p_return_at, '[)');

  v_unit_id := null;
  select u.id into v_unit_id
  from public.car_units as u
  where u.car_id = p_car_id and u.rental_location_id = p_rental_location_id
    and u.operational_status = 'active'
    and not exists (
      select 1 from public.bookings as b
      where b.car_unit_id = u.id
        and b.status in ('confirmed', 'in_progress', 'pending_payment')
        and (b.status <> 'pending_payment' or b.expires_at is null or b.expires_at > v_now)
        and pg_catalog.tstzrange(b.pickup_at, b.return_at, '[)') &&
            pg_catalog.tstzrange(p_pickup_at, p_return_at, '[)')
    )
  order by u.id
  limit 1
  for update of u;

  if v_unit_id is null then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'NO_AVAILABLE_UNIT');
  end if;

  -- Recheck the pickup clock after the allocation lock has been acquired.
  v_now := pg_catalog.clock_timestamp();
  if p_pickup_at <= v_now then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'PICKUP_IN_PAST');
  end if;
  v_expires_at := least(
    v_now + pg_catalog.make_interval(mins => (select bp.reservation_hold_minutes from public.booking_policy as bp where bp.singleton)),
    p_pickup_at
  );
  if v_expires_at <= pg_catalog.transaction_timestamp() then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'PICKUP_IN_PAST');
  end if;

  v_booking_sequence := pg_catalog.nextval('public.booking_number_seq');
  v_booking_number := 'SLT-' || pg_catalog.to_char(v_now at time zone 'UTC', 'YYMM') || '-' ||
    case when length(v_booking_sequence::text) < 8
      then pg_catalog.lpad(v_booking_sequence::text, 8, '0')
      else v_booking_sequence::text end;
  begin
    insert into public.bookings (
      booking_number, user_id, car_unit_id, pickup_at, return_at, rental_days,
      daily_rate_snapshot, rental_amount, additional_amount, discount_amount, total_amount,
      currency, status, idempotency_key, expires_at, car_id_snapshot,
      rental_location_id_snapshot, car_name_snapshot, manufacturer_name_snapshot,
      primary_image_path_snapshot, location_name_snapshot, location_address_snapshot,
      location_city_snapshot, location_province_snapshot, location_latitude_snapshot,
      location_longitude_snapshot, location_timezone_snapshot, request_fingerprint
    ) values (
      v_booking_number, v_user_id, v_unit_id, p_pickup_at, p_return_at, v_quote.rental_days,
      v_quote.daily_rate, v_quote.rental_amount, v_quote.additional_amount, v_quote.discount_amount,
      v_quote.total_amount, v_quote.currency, 'pending_payment', p_idempotency_key, v_expires_at,
      v_quote.car_id, v_quote.rental_location_id, v_quote.car_name_snapshot,
      v_quote.manufacturer_name_snapshot, v_quote.primary_image_path_snapshot,
      v_quote.location_name_snapshot, v_quote.location_address_snapshot,
      v_quote.location_city_snapshot, v_quote.location_province_snapshot,
      v_quote.location_latitude_snapshot, v_quote.location_longitude_snapshot,
      v_quote.location_timezone, v_fingerprint
    ) returning id into v_booking_id;
  exception
    when exclusion_violation then
      return pg_catalog.jsonb_build_object('ok', false, 'code', 'AVAILABILITY_CHANGED');
    when unique_violation then
      select * into v_existing from public.bookings as b
      where b.user_id = v_user_id and b.idempotency_key = p_idempotency_key;
      if found and v_existing.request_fingerprint = v_fingerprint then
        return public._booking_safe_response(v_existing.id, true);
      end if;
      if found then
        return pg_catalog.jsonb_build_object('ok', false, 'code', 'IDEMPOTENCY_CONFLICT');
      end if;
      return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_CONTENTION');
  end;

  return public._booking_safe_response(v_booking_id, false);
exception
  when sqlstate '40P01' or sqlstate '40001' then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_CONTENTION');
  when others then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_INTERNAL_ERROR');
end;
$$;

create or replace function public.cancel_booking(p_booking_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_booking public.bookings%rowtype;
  v_location_id uuid;
  v_car_id uuid;
  v_now timestamptz;
begin
  if v_user_id is null then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'AUTHENTICATION_REQUIRED');
  end if;
  if not exists (select 1 from public.profiles as p where p.id = v_user_id) then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'PROFILE_REQUIRED');
  end if;
  select b.* into v_booking
  from public.bookings as b
  where b.id = p_booking_id and b.user_id = v_user_id;
  if not found then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_NOT_FOUND');
  end if;
  select u.car_id, coalesce(v_booking.rental_location_id_snapshot, u.rental_location_id)
    into v_car_id, v_location_id
  from public.car_units as u where u.id = v_booking.car_unit_id;
  if not pg_catalog.pg_try_advisory_xact_lock(
    pg_catalog.hashtext(v_car_id::text), pg_catalog.hashtext('selat.booking.allocation')
  ) then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_CONTENTION');
  end if;

  select * into v_booking from public.bookings as b
  where b.id = p_booking_id and b.user_id = v_user_id for update;
  if not found then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_NOT_FOUND');
  end if;
  if v_booking.status = 'cancelled' then
    return public._booking_safe_response(v_booking.id, true);
  end if;
  v_now := pg_catalog.clock_timestamp();
  if v_booking.status = 'pending_payment' and v_booking.expires_at <= v_now then
    update public.bookings set status = 'expired' where id = v_booking.id;
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_EXPIRED');
  end if;
  if v_booking.status = 'expired' then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_EXPIRED');
  end if;
  if v_booking.status <> 'pending_payment' then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'INVALID_BOOKING_STATUS');
  end if;

  update public.bookings set status = 'cancelled', cancelled_at = v_now where id = v_booking.id;
  return public._booking_safe_response(v_booking.id, false);
exception
  when sqlstate '40P01' or sqlstate '40001' then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_CONTENTION');
  when others then
    return pg_catalog.jsonb_build_object('ok', false, 'code', 'BOOKING_INTERNAL_ERROR');
end;
$$;

create or replace function public.expire_pending_bookings(p_batch_size integer default 100)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_expired integer;
begin
  if p_batch_size is null or p_batch_size < 1 or p_batch_size > 500 then
    raise exception using errcode = 'P6A21', message = 'INVALID_EXPIRATION_BATCH';
  end if;

  with targets as (
    select b.id
    from public.bookings as b
    where b.status = 'pending_payment' and b.expires_at is not null
      and b.expires_at <= pg_catalog.clock_timestamp()
    order by b.expires_at, b.id
    limit p_batch_size
    for update skip locked
  )
  update public.bookings as b
  set status = 'expired'
  from targets as t
  where b.id = t.id;
  get diagnostics v_expired = row_count;
  return v_expired;
end;
$$;

create or replace function public._booking_read_rows(
  p_user_id uuid,
  p_booking_id uuid,
  p_limit integer,
  p_offset integer
)
returns setof public.booking_read_model
language sql
stable
security definer
set search_path = ''
as $$
  select row(
    b.id, b.booking_number, coalesce(b.car_id_snapshot, u.car_id),
    case when b.car_id_snapshot is null then c.name else b.car_name_snapshot end,
    case when b.car_id_snapshot is null then m.name else b.manufacturer_name_snapshot end,
    case when b.car_id_snapshot is null then image.storage_path else b.primary_image_path_snapshot end,
    coalesce(b.rental_location_id_snapshot, u.rental_location_id),
    case when b.rental_location_id_snapshot is null then l.name else b.location_name_snapshot end,
    case when b.rental_location_id_snapshot is null then l.address else b.location_address_snapshot end,
    case when b.rental_location_id_snapshot is null then l.city else b.location_city_snapshot end,
    case when b.rental_location_id_snapshot is null then l.province else b.location_province_snapshot end,
    case when b.rental_location_id_snapshot is null then l.latitude else b.location_latitude_snapshot end,
    case when b.rental_location_id_snapshot is null then l.longitude else b.location_longitude_snapshot end,
    case when b.rental_location_id_snapshot is null then l.timezone else b.location_timezone_snapshot end,
    b.pickup_at, b.return_at, b.rental_days,
    b.daily_rate_snapshot, b.total_amount, b.currency, b.status, b.expires_at, b.created_at
  )::public.booking_read_model
  from public.bookings as b
  join public.car_units as u on u.id = b.car_unit_id
  left join public.cars as c on c.id = coalesce(b.car_id_snapshot, u.car_id)
  left join public.manufacturers as m on m.id = c.manufacturer_id
  left join public.rental_locations as l on l.id = coalesce(b.rental_location_id_snapshot, u.rental_location_id)
  left join lateral (
    select ci.storage_path
    from public.car_images as ci
    where ci.car_id = coalesce(b.car_id_snapshot, u.car_id) and ci.is_published
    order by ci.is_primary desc, ci.sort_order, ci.id
    limit 1
  ) as image on true
  where b.user_id = p_user_id and (p_booking_id is null or b.id = p_booking_id)
  order by b.created_at desc, b.id desc
  limit p_limit offset p_offset
$$;
revoke all on function public._booking_read_rows(uuid, uuid, integer, integer)
  from public, anon, authenticated, service_role;

create or replace function public.get_my_bookings(p_limit integer default 20, p_offset integer default 0)
returns setof public.booking_read_model
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
begin
  if v_user_id is null then
    raise exception using errcode = 'P6A01', message = 'AUTHENTICATION_REQUIRED';
  end if;
  if not exists (select 1 from public.profiles as p where p.id = v_user_id) then
    raise exception using errcode = 'P6A02', message = 'PROFILE_REQUIRED';
  end if;
  if p_limit is null or p_limit < 1 or p_limit > 50 or p_offset is null or p_offset < 0 or p_offset > 1000 then
    raise exception using errcode = 'P6A18', message = 'INVALID_PAGINATION';
  end if;
  return query select * from public._booking_read_rows(v_user_id, null, p_limit, p_offset);
end;
$$;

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
  select * into v_row from public._booking_read_rows(v_user_id, p_booking_id, 1, 0);
  if not found then
    raise exception using errcode = 'P6A14', message = 'BOOKING_NOT_FOUND';
  end if;
  return next v_row;
end;
$$;

-- Supabase migrations run as postgres; pin definer ownership so RLS bypass and
-- trusted table access do not depend on a caller-controlled migration role.
alter function public._booking_guard_update() owner to postgres;
alter function public._booking_calculate_quote(uuid, uuid, timestamptz, timestamptz) owner to postgres;
alter function public._booking_available_unit_count(uuid, uuid, timestamptz, timestamptz, timestamptz) owner to postgres;
alter function public.get_eligible_rental_locations(uuid) owner to postgres;
alter function public.check_vehicle_availability(uuid, uuid, timestamptz, timestamptz) owner to postgres;
alter function public.get_booking_quote(uuid, uuid, timestamptz, timestamptz) owner to postgres;
alter function public._booking_safe_response(uuid, boolean) owner to postgres;
alter function public.create_booking(uuid, uuid, timestamptz, timestamptz, text, bigint) owner to postgres;
alter function public.cancel_booking(uuid) owner to postgres;
alter function public.expire_pending_bookings(integer) owner to postgres;
alter function public._booking_read_rows(uuid, uuid, integer, integer) owner to postgres;
alter function public.get_my_bookings(integer, integer) owner to postgres;
alter function public.get_booking_details(uuid) owner to postgres;

-- Every callable definer function has a fixed search_path and explicit grants.
revoke all on function public.get_eligible_rental_locations(uuid) from public, anon, authenticated, service_role;
revoke all on function public.check_vehicle_availability(uuid, uuid, timestamptz, timestamptz) from public, anon, authenticated, service_role;
revoke all on function public.get_booking_quote(uuid, uuid, timestamptz, timestamptz) from public, anon, authenticated, service_role;
revoke all on function public.create_booking(uuid, uuid, timestamptz, timestamptz, text, bigint) from public, anon, authenticated, service_role;
revoke all on function public.cancel_booking(uuid) from public, anon, authenticated, service_role;
revoke all on function public.expire_pending_bookings(integer) from public, anon, authenticated, service_role;
revoke all on function public.get_my_bookings(integer, integer) from public, anon, authenticated, service_role;
revoke all on function public.get_booking_details(uuid) from public, anon, authenticated, service_role;

grant execute on function public.get_eligible_rental_locations(uuid) to authenticated;
grant execute on function public.check_vehicle_availability(uuid, uuid, timestamptz, timestamptz) to authenticated;
grant execute on function public.get_booking_quote(uuid, uuid, timestamptz, timestamptz) to authenticated;
grant execute on function public.create_booking(uuid, uuid, timestamptz, timestamptz, text, bigint) to authenticated;
grant execute on function public.cancel_booking(uuid) to authenticated;
grant execute on function public.get_my_bookings(integer, integer) to authenticated;
grant execute on function public.get_booking_details(uuid) to authenticated;
grant execute on function public.expire_pending_bookings(integer) to service_role;

comment on table public.booking_policy is
  'Server-only booking policy; initial development assumptions are 30 days maximum, 90 days horizon, and a 15 minute hold.';
comment on column public.bookings.request_fingerprint is
  'Canonical request snapshot used to validate per-user idempotent retries, including whether an expected quote amount was supplied.';
comment on column public.bookings.car_id_snapshot is 'Car identity captured by the booking RPC; legacy rows may be null and use current catalog joins.';
comment on column public.bookings.rental_location_id_snapshot is 'Rental location captured by the booking RPC; legacy rows may be null and use the assigned unit location.';

