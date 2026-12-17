-- Phase 7C: read-only provider reconciliation. A scheduler never creates
-- new Snap orders, guesses terminal status from 404, or extends a hold.
create extension if not exists pg_net with schema extensions;
create extension if not exists pgcrypto with schema extensions;
create extension if not exists supabase_vault with schema vault;
-- API roles must not read decrypted Vault credentials.
revoke usage on schema vault from public,anon,authenticated,service_role;

alter table public.payments
  add column webhook_verified_at timestamptz,
  add column webhook_verified_count bigint not null default 0 check (webhook_verified_count>=0),
  add column reconcile_after timestamptz not null default now(),
  add column reconcile_lease uuid,
  add column reconcile_lease_until timestamptz,
  add column reconcile_failures integer not null default 0 check (reconcile_failures between 0 and 20),
  add column reconcile_checked_at timestamptz,
  add column reconcile_outcome text check (reconcile_outcome in ('verified','not_found','unavailable','mismatch')),
  add constraint payments_reconcile_lease_pair check ((reconcile_lease is null) = (reconcile_lease_until is null));
create index payments_reconcile_due_idx on public.payments(reconcile_after,id)
  where provider='midtrans_sandbox';

-- Keep a verified reversal visible, including the provider's documented
-- rare settlement -> deny or capture -> cancel transitions.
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
  if p_provider_status in ('refund','partial_refund','chargeback','partial_chargeback')
    or (p.status='succeeded' and p_provider_status in ('deny','cancel')) then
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
      provider_status=case when p_provider_status in ('settlement','capture','refund','partial_refund','chargeback','partial_chargeback','deny','cancel')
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


-- Replay protection for the short-lived signed dispatch request. It is
-- independent of per-payment leases, and private to the trusted worker.
create table public.payment_reconcile_nonces (
  nonce uuid primary key,
  received_at timestamptz not null default clock_timestamp()
);
alter table public.payment_reconcile_nonces enable row level security;
revoke all on public.payment_reconcile_nonces from public,anon,authenticated,service_role;
create index payment_reconcile_nonces_received_idx on public.payment_reconcile_nonces(received_at);

-- SQL lease only; no network request while holding transaction locks.
-- Terminal attempts are periodically checked for seven days; unresolved
-- pending attempts continue indefinitely at a slower cadence.
create or replace function public.payment_reconcile_claim(p_nonce uuid,p_limit integer default 6)
returns jsonb language plpgsql security definer set search_path=''
as $$
declare
  v_now timestamptz := clock_timestamp();
  v_rows jsonb;
begin
  if p_nonce is null or p_limit is null or p_limit not between 1 and 6 then
    return jsonb_build_object('ok',false,'code','INVALID_RECONCILE_BATCH');
  end if;
  insert into public.payment_reconcile_nonces(nonce) values(p_nonce) on conflict do nothing;
  if not found then return jsonb_build_object('ok',false,'code','RECONCILE_REPLAY'); end if;
  delete from public.payment_reconcile_nonces where received_at < v_now-interval '1 day';
  with candidates as (
    select p.id from public.payments p
    where p.provider='midtrans_sandbox' and p.reconcile_after<=v_now
      and (p.reconcile_lease_until is null or p.reconcile_lease_until<=v_now)
      and (p.status='pending' or greatest(p.created_at,coalesce(p.paid_at,p.created_at))>v_now-interval '7 days')
    order by p.reconcile_after,p.id limit p_limit for update skip locked
  ), claimed as (
    update public.payments p set reconcile_lease=gen_random_uuid(),
      reconcile_lease_until=v_now+interval '2 minutes'
    from candidates c where p.id=c.id
    returning p.id,p.provider_order_id,p.reconcile_lease
  )
  select coalesce(jsonb_agg(jsonb_build_object('payment_id',id,'order_id',provider_order_id,
    'lease',reconcile_lease) order by id),'[]'::jsonb) into v_rows from claimed;
  return jsonb_build_object('ok',true,'claims',v_rows);
end;
$$;

create or replace function public.payment_reconcile_finish(p_payment_id uuid,p_lease uuid,p_outcome text)
returns jsonb language plpgsql security definer set search_path=''
as $$
declare
  p public.payments%rowtype;
  v_now timestamptz;
  v_failures integer;
  v_delay interval;
  v_review text;
begin
  if p_outcome is null or p_outcome not in ('verified','not_found','unavailable','mismatch') then
    return jsonb_build_object('ok',false,'code','INVALID_RECONCILE_OUTCOME');
  end if;
  select * into p from public.payments where id=p_payment_id and provider='midtrans_sandbox' for update;
  v_now:=clock_timestamp();
  if not found or p_lease is null or p.reconcile_lease is distinct from p_lease
      or p.reconcile_lease_until<=v_now then
    return jsonb_build_object('ok',false,'code','RECONCILE_LEASE_LOST');
  end if;
  v_failures:=case when p_outcome='verified' then 0 else least(p.reconcile_failures+1,20) end;
  v_review:=p.reconciliation_reason;
  if p_outcome='mismatch' then
    v_review:=coalesce(v_review,'PROVIDER_MISMATCH');
  end if;
  if p.status='pending' and p.expires_at+interval '24 hours'<=v_now then
    v_review:=coalesce(v_review,'UNRESOLVED_AFTER_DEADLINE');
    v_delay:=interval '1 day';
  elsif p.status<>'pending' then
    v_delay:=interval '1 day';
  elsif p.expires_at<=v_now then
    v_delay:=make_interval(mins=>least(60,5*(1+v_failures)));
  else
    v_delay:=make_interval(mins=>least(5,1+v_failures));
  end if;
  update public.payments set reconcile_lease=null,reconcile_lease_until=null,
    reconcile_checked_at=v_now,reconcile_outcome=p_outcome,reconcile_failures=v_failures,
    reconcile_after=v_now+v_delay,reconciliation_reason=v_review
    where id=p.id;
  return jsonb_build_object('ok',true);
end;
$$;

-- Delivery observability only; duplicate deliveries may increment the counter
-- but never mutate the amount, payment status or booking status.
create or replace function public.payment_note_webhook(p_payment_id uuid)
returns jsonb language plpgsql security definer set search_path=''
as $$
begin
  update public.payments set webhook_verified_at=clock_timestamp(),
    webhook_verified_count=webhook_verified_count+1
    where id=p_payment_id and provider='midtrans_sandbox' and verified_at is not null;
  if not found then return jsonb_build_object('ok',false,'code','PAYMENT_NOT_FOUND'); end if;
  return jsonb_build_object('ok',true);
end;
$$;
alter function public.payment_note_webhook(uuid) owner to postgres;
revoke all on function public.payment_note_webhook(uuid) from public,anon,authenticated,service_role;
grant execute on function public.payment_note_webhook(uuid) to service_role;

-- Keep only request IDs and timestamps, so operators can correlate cron
-- dispatch with pg_net HTTP responses without retaining credentials/payloads.
create table public.payment_reconcile_dispatches (
  request_id bigint primary key,
  dispatched_at timestamptz not null default clock_timestamp()
);
alter table public.payment_reconcile_dispatches enable row level security;
revoke all on public.payment_reconcile_dispatches from public,anon,authenticated,service_role;
create index payment_reconcile_dispatches_time_idx on public.payment_reconcile_dispatches(dispatched_at);

-- HMAC dispatch: the queue receives only a timestamp, nonce and short-lived
-- signature, not the persistent secret, merchant key or service-role key.
-- Vault is populated explicitly by the operator; migration does not dispatch.
create or replace function public.payment_reconcile_dispatch()
returns bigint language plpgsql security definer set search_path=''
as $$
declare
  v_url text;
  v_secret text;
  v_time text;
  v_nonce text;
  v_signature text;
  v_request_id bigint;
begin
  if not exists(select 1 from public.payments p where p.provider='midtrans_sandbox'
      and p.reconcile_after<=clock_timestamp()
      and (p.reconcile_lease_until is null or p.reconcile_lease_until<=clock_timestamp())
      and (p.status='pending' or greatest(p.created_at,coalesce(p.paid_at,p.created_at))>clock_timestamp()-interval '7 days')) then
    return null;
  end if;
  select decrypted_secret into v_url from vault.decrypted_secrets where name='selat_payment_reconcile_url';
  select decrypted_secret into v_secret from vault.decrypted_secrets where name='selat_payment_reconcile_secret';
  if v_url is null or v_secret is null then return null; end if;
  if v_secret !~ '^[0-9a-f]{64}$' or not (
      v_url ~ '^https://[a-z0-9-]+[.]supabase[.]co/functions/v1/payment-reconcile$'
      or v_url in ('http://supabase_kong_selat-local:8000/functions/v1/payment-reconcile',
                   'http://kong:8000/functions/v1/payment-reconcile')) then
    raise exception 'Invalid reconciliation configuration';
  end if;
  v_time:=floor(extract(epoch from clock_timestamp()))::bigint::text;
  v_nonce:=gen_random_uuid()::text;
  v_signature:=encode(extensions.hmac(convert_to('selat-reconcile-v1:'||v_time||':'||v_nonce,'UTF8'),
    decode(v_secret,'hex'),'sha256'),'hex');
  v_request_id:=net.http_post(url:=v_url,body:='{}'::jsonb,
    headers:=jsonb_build_object('Content-Type','application/json',
      'X-Selat-Time',v_time,'X-Selat-Nonce',v_nonce,'X-Selat-Signature',v_signature),
    timeout_milliseconds:=55000);
  insert into public.payment_reconcile_dispatches(request_id) values(v_request_id);
  return v_request_id;
end;
$$;

alter function public.payment_reconcile_claim(uuid,integer) owner to postgres;
alter function public.payment_reconcile_finish(uuid,uuid,text) owner to postgres;
alter function public.payment_reconcile_dispatch() owner to postgres;
revoke all on function public.payment_reconcile_claim(uuid,integer) from public,anon,authenticated,service_role;
revoke all on function public.payment_reconcile_finish(uuid,uuid,text) from public,anon,authenticated,service_role;
revoke all on function public.payment_reconcile_dispatch() from public,anon,authenticated,service_role;
grant execute on function public.payment_reconcile_claim(uuid,integer) to service_role;
grant execute on function public.payment_reconcile_finish(uuid,uuid,text) to service_role;
-- Explicit activation after secrets and Edge runtime are configured.
select cron.schedule('selat-reconcile-payments','* * * * *','select public.payment_reconcile_dispatch();');
select cron.alter_job(job_id:=jobid,active:=false) from cron.job where jobname='selat-reconcile-payments';
select cron.schedule('selat-payment-cron-log-retention','23 3 * * *',
  'delete from cron.job_run_details where end_time < now() - interval ''14 days'' and jobid in (select jobid from cron.job where jobname in (''selat-reconcile-payments'',''selat-payment-cron-log-retention'')); delete from public.payment_reconcile_dispatches where dispatched_at < now() - interval ''14 days'';');
