-- Relational foundation only. Booking/payment state transitions remain trusted server work.
create extension if not exists btree_gist with schema extensions;
create extension if not exists pgtap with schema extensions;

create or replace function public.set_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  new.updated_at := pg_catalog.now();
  return new;
end;
$$;
revoke all on function public.set_updated_at() from public, anon, authenticated;

create table public.profiles (
  id uuid primary key references auth.users(id) on delete restrict,
  full_name text,
  phone text,
  avatar_path text,
  birth_date date,
  birth_place text,
  occupation text,
  address text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint profiles_full_name_nonempty check (full_name is null or length(btrim(full_name)) > 0),
  constraint profiles_phone_nonempty check (phone is null or length(btrim(phone)) > 0),
  constraint profiles_avatar_path_owned check (
    avatar_path is null or avatar_path ~ ('^' || id::text || '/[[:alnum:]_-]+\.(jpg|jpeg|png|webp)$')
  )
);

create or replace function public.create_profile_for_auth_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  -- Optional metadata is deliberately ignored: registration must not fail on malformed metadata.
  insert into public.profiles (id) values (new.id)
  on conflict (id) do nothing;
  return new;
end;
$$;
revoke all on function public.create_profile_for_auth_user() from public, anon, authenticated;
create trigger on_auth_user_created_create_profile
  after insert on auth.users
  for each row execute function public.create_profile_for_auth_user();

create table public.manufacturers (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  slug text not null,
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint manufacturers_name_nonempty check (length(btrim(name)) > 0),
  constraint manufacturers_slug_nonempty check (length(btrim(slug)) > 0),
  constraint manufacturers_name_key unique (name),
  constraint manufacturers_slug_key unique (slug)
);

create table public.rental_locations (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  address text not null,
  city text not null,
  province text not null,
  postal_code text,
  latitude double precision,
  longitude double precision,
  timezone text not null default 'Asia/Jakarta',
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint rental_locations_name_nonempty check (length(btrim(name)) > 0),
  constraint rental_locations_latitude_range check (latitude is null or latitude between -90 and 90),
  constraint rental_locations_longitude_range check (longitude is null or longitude between -180 and 180),
  constraint rental_locations_coordinate_pair check ((latitude is null) = (longitude is null)),
  constraint rental_locations_latitude_finite check (latitude is null or (latitude > '-Infinity'::float8 and latitude < 'Infinity'::float8)),
  constraint rental_locations_longitude_finite check (longitude is null or (longitude > '-Infinity'::float8 and longitude < 'Infinity'::float8))
);

create table public.cars (
  id uuid primary key default gen_random_uuid(),
  manufacturer_id uuid not null references public.manufacturers(id) on delete restrict,
  name text not null,
  slug text not null unique,
  vehicle_type text not null,
  production_year smallint,
  transmission text,
  fuel_type text,
  seating_capacity smallint not null,
  daily_rate bigint not null,
  description text,
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint cars_name_nonempty check (length(btrim(name)) > 0),
  constraint cars_vehicle_type_nonempty check (length(btrim(vehicle_type)) > 0),
  constraint cars_production_year_valid check (production_year is null or production_year between 1886 and 2200),
  constraint cars_seating_capacity_positive check (seating_capacity > 0),
  constraint cars_daily_rate_nonnegative check (daily_rate >= 0),
  constraint cars_transmission_valid check (transmission is null or transmission in ('automatic', 'manual', 'cvt', 'other')),
  constraint cars_fuel_type_valid check (fuel_type is null or fuel_type in ('gasoline', 'diesel', 'hybrid', 'electric', 'other'))
);

create table public.car_units (
  id uuid primary key default gen_random_uuid(),
  car_id uuid not null references public.cars(id) on delete restrict,
  rental_location_id uuid not null references public.rental_locations(id) on delete restrict,
  unit_code text not null unique,
  registration_number text unique,
  operational_status text not null default 'active',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint car_units_code_nonempty check (length(btrim(unit_code)) > 0),
  constraint car_units_status_valid check (operational_status in ('active', 'maintenance', 'inactive'))
);

create table public.car_images (
  id uuid primary key default gen_random_uuid(),
  car_id uuid not null references public.cars(id) on delete restrict,
  storage_path text not null unique,
  image_type text not null default 'gallery',
  sort_order integer not null default 0,
  is_primary boolean not null default false,
  is_published boolean not null default true,
  created_at timestamptz not null default now(),
  constraint car_images_path_nonempty check (length(btrim(storage_path)) > 0),
  constraint car_images_type_valid check (image_type in ('exterior', 'interior', 'gallery')),
  constraint car_images_sort_order_nonnegative check (sort_order >= 0)
);
create unique index car_images_one_primary_per_car on public.car_images(car_id) where is_primary;

create table public.bookings (
  id uuid primary key default gen_random_uuid(),
  booking_number text not null unique,
  user_id uuid not null references public.profiles(id) on delete restrict,
  car_unit_id uuid not null references public.car_units(id) on delete restrict,
  pickup_at timestamptz not null,
  return_at timestamptz not null,
  rental_days integer not null,
  daily_rate_snapshot bigint not null,
  rental_amount bigint not null,
  additional_amount bigint not null default 0,
  discount_amount bigint not null default 0,
  total_amount bigint not null,
  currency text not null default 'IDR',
  status text not null default 'pending_payment',
  idempotency_key text,
  expires_at timestamptz,
  confirmed_at timestamptz,
  cancelled_at timestamptz,
  completed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint bookings_period_valid check (return_at > pickup_at),
  constraint bookings_days_positive check (rental_days > 0),
  constraint bookings_amounts_nonnegative check (
    daily_rate_snapshot >= 0 and rental_amount >= 0 and additional_amount >= 0
    and discount_amount >= 0 and total_amount >= 0
  ),
  constraint bookings_currency_idr check (currency = 'IDR'),
  constraint bookings_total_consistent check (total_amount = rental_amount + additional_amount - discount_amount),
  constraint bookings_status_valid check (status in ('pending_payment', 'confirmed', 'in_progress', 'completed', 'cancelled', 'expired')),
  constraint bookings_idempotency_key_nonempty check (idempotency_key is null or length(btrim(idempotency_key)) > 0),
  constraint bookings_expiry_after_creation check (expires_at is null or expires_at > created_at),
  constraint bookings_no_active_unit_overlap exclude using gist (
    car_unit_id with =,
    tstzrange(pickup_at, return_at, '[)') with &&
  ) where (status in ('pending_payment', 'confirmed', 'in_progress'))
);
create unique index bookings_user_idempotency_key_key on public.bookings(user_id, idempotency_key) where idempotency_key is not null;

create table public.payments (
  id uuid primary key default gen_random_uuid(),
  booking_id uuid not null references public.bookings(id) on delete restrict,
  provider text not null,
  provider_transaction_id text,
  payment_method text,
  amount bigint not null,
  currency text not null default 'IDR',
  status text not null default 'pending',
  idempotency_key text,
  paid_at timestamptz,
  expires_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint payments_provider_nonempty check (length(btrim(provider)) > 0),
  constraint payments_amount_nonnegative check (amount >= 0),
  constraint payments_currency_idr check (currency = 'IDR'),
  constraint payments_status_valid check (status in ('pending', 'succeeded', 'failed', 'expired', 'cancelled')),
  constraint payments_provider_transaction_unique unique (provider, provider_transaction_id),
  constraint payments_idempotency_key_nonempty check (idempotency_key is null or length(btrim(idempotency_key)) > 0),
  constraint payments_provider_idempotency_unique unique (provider, idempotency_key)
);

create index cars_manufacturer_id_idx on public.cars(manufacturer_id);
create index cars_active_manufacturer_idx on public.cars(manufacturer_id, name) where is_active;
create index car_units_car_location_status_idx on public.car_units(car_id, rental_location_id, operational_status);
create index car_units_location_id_idx on public.car_units(rental_location_id);
create index car_images_published_car_order_idx on public.car_images(car_id, sort_order, id) where is_published;
create index bookings_user_created_idx on public.bookings(user_id, created_at desc);
create index bookings_car_unit_id_idx on public.bookings(car_unit_id);
create index bookings_expiration_idx on public.bookings(expires_at) where status = 'pending_payment' and expires_at is not null;
create index payments_booking_created_idx on public.payments(booking_id, created_at desc);

do $$
declare t text;
begin
  foreach t in array array['profiles','manufacturers','rental_locations','cars','car_units','bookings','payments'] loop
    execute format('create trigger %I_set_updated_at before update on public.%I for each row execute function public.set_updated_at()', t, t);
  end loop;
end;
$$;

alter table public.profiles enable row level security;
alter table public.manufacturers enable row level security;
alter table public.rental_locations enable row level security;
alter table public.cars enable row level security;
alter table public.car_units enable row level security;
alter table public.car_images enable row level security;
alter table public.bookings enable row level security;
alter table public.payments enable row level security;

revoke all on public.profiles, public.manufacturers, public.rental_locations, public.cars,
  public.car_units, public.car_images, public.bookings, public.payments from anon, authenticated;
grant select on public.profiles to authenticated;
grant update (full_name, phone, avatar_path, birth_date, birth_place, occupation, address) on public.profiles to authenticated;
grant select on public.manufacturers, public.rental_locations, public.cars, public.car_images to anon, authenticated;
grant select on public.bookings to authenticated;
grant select (id, booking_id, payment_method, amount, currency, status, paid_at, expires_at, created_at, updated_at)
  on public.payments to authenticated;

create policy profiles_select_own on public.profiles for select to authenticated using ((select auth.uid()) = id);
create policy profiles_update_own on public.profiles for update to authenticated
  using ((select auth.uid()) = id) with check ((select auth.uid()) = id);

create policy manufacturers_read_active on public.manufacturers for select to anon, authenticated using (is_active);
create policy locations_read_active on public.rental_locations for select to anon, authenticated using (is_active);
create policy cars_read_published on public.cars for select to anon, authenticated using (
  is_active and exists (select 1 from public.manufacturers m where m.id = manufacturer_id and m.is_active)
);
create policy car_images_read_published on public.car_images for select to anon, authenticated using (
  is_published and exists (select 1 from public.cars c join public.manufacturers m on m.id = c.manufacturer_id
    where c.id = car_id and c.is_active and m.is_active)
);

create policy bookings_select_own on public.bookings for select to authenticated using ((select auth.uid()) = user_id);
create policy payments_select_own_booking on public.payments for select to authenticated using (
  exists (select 1 from public.bookings b where b.id = booking_id and b.user_id = (select auth.uid()))
);

-- car_units has RLS enabled and no client grants or policies: internal fleet details stay private.

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('car-images', 'car-images', true, 5242880, array['image/jpeg','image/png','image/webp']);
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('avatars', 'avatars', false, 2097152, array['image/jpeg','image/png','image/webp']);

create policy avatar_read_own on storage.objects for select to authenticated using (
  bucket_id = 'avatars' and array_length(storage.foldername(name), 1) = 1
  and (storage.foldername(name))[1] = (select auth.uid())::text
);
create policy avatar_insert_own on storage.objects for insert to authenticated with check (
  bucket_id = 'avatars' and array_length(storage.foldername(name), 1) = 1
  and (storage.foldername(name))[1] = (select auth.uid())::text
);
create policy avatar_update_own on storage.objects for update to authenticated
  using (bucket_id = 'avatars' and array_length(storage.foldername(name), 1) = 1
    and (storage.foldername(name))[1] = (select auth.uid())::text)
  with check (bucket_id = 'avatars' and array_length(storage.foldername(name), 1) = 1
    and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy avatar_delete_own on storage.objects for delete to authenticated using (
  bucket_id = 'avatars' and array_length(storage.foldername(name), 1) = 1
  and (storage.foldername(name))[1] = (select auth.uid())::text
);
create policy car_images_public_read on storage.objects for select to anon, authenticated using (bucket_id = 'car-images');
-- No client write policies exist for car-images or booking-documents.
