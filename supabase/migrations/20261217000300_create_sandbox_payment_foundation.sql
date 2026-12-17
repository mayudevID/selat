-- Phase 7A. Sandbox only. Payment observations come from a trusted Edge
-- Function that independently calls Midtrans GET Status; never from clients.
alter table public.payments
  add column provider_order_id text,
  add column checkout_token text,
  add column checkout_url text,
  add column checkout_state text not null default 'unmanaged',
  add column provider_status text,
  add column verified_at timestamptz,
  add column reconciliation_reason text,
  add constraint payments_checkout_state_valid check
    (checkout_state in ('unmanaged','creating','ready','unknown')),
  add constraint payments_midtrans_order_valid check
    (provider <> 'midtrans_sandbox' or
      (provider_order_id is not null and provider_order_id ~ '^SLT-SB-[0-9a-f]{32}$'
       and checkout_state <> 'unmanaged' and expires_at is not null)),
  add constraint payments_checkout_pair check
    ((checkout_token is null) = (checkout_url is null));

create unique index payments_midtrans_order_idx on public.payments(provider_order_id)
  where provider = 'midtrans_sandbox';
create unique index payments_midtrans_pending_idx on public.payments(booking_id)
  where provider = 'midtrans_sandbox' and status = 'pending';
create index payments_midtrans_review_idx on public.payments(verified_at)
  where provider = 'midtrans_sandbox' and reconciliation_reason is not null;

-- Existing customer column grants remain unchanged. No new provider or
-- checkout fields are exposed through the payments table.
create or replace function public._payment_internal_view(p_id uuid)
returns jsonb language sql stable security definer set search_path = ''
as $$
  select pg_catalog.jsonb_build_object(
    'payment_id',p.id,'booking_id',p.booking_id,'order_id',p.provider_order_id,
    'amount',p.amount::text,'currency',p.currency,'status',p.status,
    'checkout_state',p.checkout_state,'checkout_token',p.checkout_token,
    'checkout_url',p.checkout_url,'expires_at',p.expires_at,
    'provider_status',p.provider_status,'verified_at',p.verified_at,
    'reconciliation_reason',p.reconciliation_reason,'booking_status',b.status,
    'booking_expires_at',b.expires_at,'paid_at',p.paid_at
  )
  from public.payments p join public.bookings b on b.id=p.booking_id
  where p.id=p_id and p.provider='midtrans_sandbox'
$$;
revoke all on function public._payment_internal_view(uuid) from public,anon,authenticated,service_role;

-- Always acquire the booking row BEFORE the payment row. Expiration and
-- cancellation already serialize on that booking row. External HTTP is
-- deliberately performed outside SQL transactions.
create or replace function public.payment_prepare(p_owner uuid,p_booking_id uuid)
returns jsonb language plpgsql security definer set search_path = ''
as $$
declare
  b public.bookings%rowtype;
  p public.payments%rowtype;
  v_now timestamptz;
  v_id uuid;
  v_minutes integer;
  v_start timestamptz;
begin
  select * into b from public.bookings
    where id=p_booking_id and user_id=p_owner for update;
  if not found then return jsonb_build_object('ok',false,'code','BOOKING_NOT_FOUND'); end if;
  v_now := clock_timestamp();
  if b.status='pending_payment' and b.expires_at <= v_now then
    update public.bookings set status='expired' where id=b.id;
    return jsonb_build_object('ok',false,'code','BOOKING_EXPIRED');
  end if;
  if b.status <> 'pending_payment' or b.expires_at is null then
    return jsonb_build_object('ok',false,'code','INVALID_BOOKING_STATUS');
  end if;
  if exists(select 1 from public.payments where booking_id=b.id
    and (status='succeeded' or reconciliation_reason is not null)) then
    return jsonb_build_object('ok',false,'code','PAYMENT_REVIEW_REQUIRED');
  end if;
  select * into p from public.payments where booking_id=b.id
    and provider='midtrans_sandbox' and status='pending' for update;
  if found then
    return jsonb_build_object('ok',true,'should_create',false,'payment',public._payment_internal_view(p.id));
  end if;
  -- Do not silently coexist with an open attempt from a different provider.
  if exists(select 1 from public.payments where booking_id=b.id and status='pending') then
    return jsonb_build_object('ok',false,'code','PAYMENT_REVIEW_REQUIRED');
  end if;
  -- Snap amounts must be positive, exactly representable as JSON integers.
  if b.total_amount <= 0 or b.total_amount > 9007199254740991 or b.currency <> 'IDR' then
    return jsonb_build_object('ok',false,'code','INVALID_PAYMENT_AMOUNT');
  end if;
  -- Midtrans documents five minutes as the conservative minimum expiry.
  -- Leave a 30s safety margin for the provider call. Never extend a hold.
  v_start := date_trunc('second',v_now);
  v_minutes := least(15,floor(extract(epoch from (b.expires_at-v_start-interval '30 seconds'))/60)::integer);
  if v_minutes < 5 then
    return jsonb_build_object('ok',false,'code','INSUFFICIENT_HOLD_TIME');
  end if;
  v_id := gen_random_uuid();
  insert into public.payments(id,booking_id,provider,provider_order_id,amount,currency,status,
    checkout_state,idempotency_key,expires_at)
  values(v_id,b.id,'midtrans_sandbox','SLT-SB-'||replace(v_id::text,'-',''),
    b.total_amount,b.currency,'pending','creating',v_id::text,v_start+make_interval(mins=>v_minutes));
  return jsonb_build_object('ok',true,'should_create',true,'expiry_start',v_start,
    'expiry_minutes',v_minutes,'payment',public._payment_internal_view(v_id));
end;
$$;

create or replace function public.payment_record_checkout(
  p_payment_id uuid,p_token text,p_url text
) returns jsonb language plpgsql security definer set search_path = ''
as $$
declare
  p public.payments%rowtype;
  b public.bookings%rowtype;
begin
  select * into p from public.payments where id=p_payment_id and provider='midtrans_sandbox';
  if not found then return jsonb_build_object('ok',false,'code','PAYMENT_NOT_FOUND'); end if;
  select * into b from public.bookings where id=p.booking_id for update;
  select * into p from public.payments where id=p_payment_id for update;
  if p_token is null and p_url is null then
    if p.checkout_state='creating' then
      update public.payments set checkout_state='unknown' where id=p.id;
    end if;
  elsif p_token is null or p_url is null or p_token !~ '^[A-Za-z0-9_-]{1,128}$'
      or length(p_url)>512 or p_url <> 'https://app.sandbox.midtrans.com/snap/v3/redirection/'||p_token then
    return jsonb_build_object('ok',false,'code','INVALID_CHECKOUT');
  elsif p.checkout_state in ('creating','unknown') then
    update public.payments set checkout_state='ready',checkout_token=p_token,checkout_url=p_url where id=p.id;
  elsif p.checkout_token is distinct from p_token or p.checkout_url is distinct from p_url then
    return jsonb_build_object('ok',false,'code','CHECKOUT_CONFLICT');
  end if;
  return jsonb_build_object('ok',true,'payment',public._payment_internal_view(p.id));
end;
$$;

create or replace function public.payment_get_owned(p_owner uuid,p_booking_id uuid)
returns jsonb language plpgsql security definer set search_path = ''
as $$
declare
  v_rows jsonb;
begin
  if not exists(select 1 from public.bookings where id=p_booking_id and user_id=p_owner) then
    return jsonb_build_object('ok',false,'code','BOOKING_NOT_FOUND');
  end if;
  select coalesce(jsonb_agg(public._payment_internal_view(q.id) order by q.created_at desc,q.id desc),'[]'::jsonb)
  into v_rows from (
    select id,created_at from public.payments where booking_id=p_booking_id
      and provider='midtrans_sandbox' order by created_at desc,id desc limit 50
  ) q;
  return jsonb_build_object('ok',true,'payments',v_rows);
end;
$$;

-- Trusted observation processing. A verified provider success is recorded
-- even if it cannot confirm a booking; it must never resurrect an expired
-- or cancelled hold, or hide a duplicate/late payment from operations.
create or replace function public.payment_apply_verified(
  p_order_id text,p_transaction_id text,p_amount bigint,p_currency text,
  p_provider_status text,p_fraud_status text,p_method text
) returns jsonb language plpgsql security definer set search_path = ''
as $$
declare
  p public.payments%rowtype;
  b public.bookings%rowtype;
  v_now timestamptz;
  v_status text;
  v_review text;
begin
  -- Serialize observations sharing a provider transaction ID before acquiring
  -- booking/payment rows, including observations for different bookings.
  if p_transaction_id is not null then
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtext(p_transaction_id),
      pg_catalog.hashtext('selat.payment.provider_transaction'));
  end if;
  select * into p from public.payments
    where provider='midtrans_sandbox' and provider_order_id=p_order_id;
  if not found then return jsonb_build_object('ok',false,'code','PAYMENT_NOT_FOUND'); end if;
  select * into b from public.bookings where id=p.booking_id for update;
  select * into p from public.payments where id=p.id for update;
  v_now := clock_timestamp();
  if p_transaction_id is null or length(p_transaction_id) not between 1 and 128
    or p_amount is distinct from p.amount or p_currency is distinct from p.currency
    or (p.provider_transaction_id is not null and p.provider_transaction_id <> p_transaction_id)
    or exists(select 1 from public.payments x where x.provider=p.provider
      and x.provider_transaction_id=p_transaction_id and x.id<>p.id) then
    update public.payments set reconciliation_reason=coalesce(reconciliation_reason,'PROVIDER_MISMATCH'),
      verified_at=v_now where id=p.id;
    return jsonb_build_object('ok',false,'code','PROVIDER_MISMATCH');
  end if;
  -- Expire only a due booking; the existing guard permits this transition.
  if b.status='pending_payment' and b.expires_at <= v_now then
    update public.bookings set status='expired' where id=b.id;
    b.status := 'expired';
  end if;
  v_review := p.reconciliation_reason;
  if p_provider_status in ('refund','partial_refund','chargeback','partial_chargeback') then
    v_review := coalesce(v_review,'PROVIDER_REVERSAL');
  elsif p_provider_status in ('settlement','capture')
    and (p_fraud_status='accept' or (p_provider_status='settlement' and p_fraud_status is null)) then
    v_status := 'succeeded';
  elsif p_provider_status in ('pending','authorize') or
    (p_provider_status='capture' and p_fraud_status='challenge') then
    v_status := 'pending';
  elsif p_provider_status in ('deny','failure') or
    (p_provider_status='capture' and p_fraud_status='deny') then
    v_status := 'failed';
  elsif p_provider_status='expire' then v_status := 'expired';
  elsif p_provider_status='cancel' then v_status := 'cancelled';
  else v_review := coalesce(v_review,'UNSUPPORTED_PROVIDER_STATUS');
  end if;

  if v_status='succeeded' and p.status<>'succeeded' then
    if p.status<>'pending' then
      v_review := coalesce(v_review,'SUCCESS_AFTER_TERMINAL_PAYMENT');
    elsif b.status<>'pending_payment' or b.expires_at is null or b.expires_at<=v_now then
      v_review := coalesce(v_review,'BOOKING_NO_LONGER_PAYABLE');
    elsif exists(select 1 from public.payments where booking_id=b.id and id<>p.id and status='succeeded') then
      v_review := coalesce(v_review,'DUPLICATE_PAYMENT');
    elsif exists(select 1 from public.payments where booking_id=b.id and id<>p.id and reconciliation_reason is not null) then
      v_review := coalesce(v_review,'BOOKING_PAYMENT_REVIEW');
    end if;
    update public.payments set status='succeeded',paid_at=v_now,
      provider_transaction_id=p_transaction_id,provider_status=p_provider_status,
      payment_method=left(p_method,64),verified_at=v_now,reconciliation_reason=v_review
      where id=p.id;
    if v_review is null then
      update public.bookings set status='confirmed',confirmed_at=v_now where id=b.id;
    end if;
  elsif p.status='succeeded' then
    -- Success is absorbing. A refund/chargeback is a review event, not
    -- permission to change confirmed rental lifecycle. Ignore stale pending.
    update public.payments set verified_at=v_now,reconciliation_reason=v_review,
      provider_status=case when p_provider_status in ('settlement','capture','refund','partial_refund','chargeback','partial_chargeback')
        then p_provider_status else provider_status end where id=p.id;
  else
    update public.payments set
      status=case when p.status='pending' then coalesce(v_status,p.status) else p.status end,
      provider_transaction_id=p_transaction_id,
      provider_status=case when p.status='pending' or v_status=p.status then p_provider_status else provider_status end,
      payment_method=coalesce(left(p_method,64),payment_method),verified_at=v_now,
      reconciliation_reason=v_review where id=p.id;
  end if;
  return jsonb_build_object('ok',true,'payment',public._payment_internal_view(p.id));
end;
$$;

-- Every trusted RPC has an explicit service-role-only grant. A client JWT
-- cannot submit a verified status, choose the amount, or create an attempt.
alter function public._payment_internal_view(uuid) owner to postgres;
alter function public.payment_prepare(uuid,uuid) owner to postgres;
alter function public.payment_record_checkout(uuid,text,text) owner to postgres;
alter function public.payment_get_owned(uuid,uuid) owner to postgres;
alter function public.payment_apply_verified(text,text,bigint,text,text,text,text) owner to postgres;
revoke all on function public.payment_prepare(uuid,uuid) from public,anon,authenticated,service_role;
revoke all on function public.payment_record_checkout(uuid,text,text) from public,anon,authenticated,service_role;
revoke all on function public.payment_get_owned(uuid,uuid) from public,anon,authenticated,service_role;
revoke all on function public.payment_apply_verified(text,text,bigint,text,text,text,text) from public,anon,authenticated,service_role;
grant execute on function public.payment_prepare(uuid,uuid) to service_role;
grant execute on function public.payment_record_checkout(uuid,text,text) to service_role;
grant execute on function public.payment_get_owned(uuid,uuid) to service_role;
grant execute on function public.payment_apply_verified(text,text,bigint,text,text,text,text) to service_role;
