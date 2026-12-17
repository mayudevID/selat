begin;

select plan(42);

select ok((select not active and schedule='* * * * *' and command='select public.payment_reconcile_dispatch();' from cron.job where jobname='selat-reconcile-payments'),'scheduler installed but inactive until operator configures it');

select ok(not has_function_privilege('authenticated','public.payment_reconcile_claim(uuid,integer)','execute')
 and not has_function_privilege('anon','public.payment_reconcile_finish(uuid,uuid,text)','execute')
 and not has_function_privilege('service_role','public.payment_reconcile_dispatch()','execute'),
 'only trusted worker may claim or finish, dispatch admin only');

-- Supabase owns the Vault extension and grants service_role access at SQL
-- level. It is a trusted server identity, not a customer. The Data API
-- schema allowlist is tested against actual PostgREST in the contract suite.
select ok(not has_schema_privilege('anon','vault','usage'),'anon cannot use Vault schema');
select ok(not has_schema_privilege('authenticated','vault','usage'),'authenticated cannot use Vault schema');

set local role anon;
select throws_ok('select id from vault.decrypted_secrets limit 0','42501',null,
 'anon cannot query decrypted Vault view');
reset role;
set local role authenticated;
select throws_ok('select id from vault.decrypted_secrets limit 0','42501',null,
 'authenticated cannot query decrypted Vault view');
reset role;

select ok(has_function_privilege('service_role','public.payment_reconcile_claim(uuid,integer)','execute')
 and has_function_privilege('service_role','public.payment_reconcile_finish(uuid,uuid,text)','execute'),
 'service can process leased batches');

select ok(not has_table_privilege('authenticated','public.payment_reconcile_nonces','select')
 and not has_column_privilege('authenticated','public.payments','reconcile_lease','select'),
 'leases and replay ledger are private');

select is(public.payment_reconcile_claim('5a000000-0000-4000-8000-000000000001'::uuid,7)->>'code','INVALID_RECONCILE_BATCH','batch limit enforced');

insert into auth.users(id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at)
 values('58000000-0000-4000-8000-000000000001'::uuid,'authenticated','authenticated','pay-reconcile@selat.invalid','',now(),now(),now());

insert into public.bookings(id,booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status,created_at,expires_at)
select ('59000000-0000-4000-8000-00000000000'||n)::uuid,'PG-REC-'||n,'58000000-0000-4000-8000-000000000001'::uuid,
'40000000-0000-4000-8000-000000000001',now()+make_interval(days=>n*2),now()+make_interval(days=>n*2+1),
1,450000,450000,450000,'pending_payment',now()-interval '1 second',now()+interval '15 minutes'
from generate_series(1,3) n;

select set_config('selat.reconcile.payment_1',public.payment_prepare('58000000-0000-4000-8000-000000000001'::uuid,'59000000-0000-4000-8000-000000000001'::uuid)->'payment'->>'payment_id',true);

select set_config('selat.reconcile.payment_2',public.payment_prepare('58000000-0000-4000-8000-000000000001'::uuid,'59000000-0000-4000-8000-000000000002'::uuid)->'payment'->>'payment_id',true);

select set_config('selat.reconcile.payment_3',public.payment_prepare('58000000-0000-4000-8000-000000000001'::uuid,'59000000-0000-4000-8000-000000000003'::uuid)->'payment'->>'payment_id',true);

update public.payments set reconcile_after=clock_timestamp()-interval '1 minute' where id in (current_setting('selat.reconcile.payment_1')::uuid,current_setting('selat.reconcile.payment_2')::uuid,current_setting('selat.reconcile.payment_3')::uuid);

select is(public.payment_reconcile_dispatch(),null::bigint,'unconfigured dispatch is a safe no-op');

select set_config('selat.reconcile.batch',(public.payment_reconcile_claim('5a000000-0000-4000-8000-000000000001'::uuid,2)->'claims')::text,true);

select is(jsonb_array_length(current_setting('selat.reconcile.batch')::jsonb),2,'claim bounded at requested size');

select is(public.payment_reconcile_claim('5a000000-0000-4000-8000-000000000001'::uuid,6)->>'code','RECONCILE_REPLAY','same signed nonce cannot claim more work');

select is(jsonb_array_length(public.payment_reconcile_claim('5a000000-0000-4000-8000-000000000002'::uuid,6)->'claims'),1,'second worker receives only unleased row');

select is(jsonb_array_length(public.payment_reconcile_claim('5a000000-0000-4000-8000-000000000003'::uuid,6)->'claims'),0,'all active leases exclude duplicate claims');

select is(public.payment_reconcile_finish(current_setting('selat.reconcile.payment_1')::uuid,'5a000000-0000-4000-8000-000000000009'::uuid,'verified')->>'code','RECONCILE_LEASE_LOST','wrong lease cannot finish');

select is(public.payment_reconcile_finish(current_setting('selat.reconcile.payment_1')::uuid,(select reconcile_lease from public.payments where id=current_setting('selat.reconcile.payment_1')::uuid),'not_found')->>'ok','true','404 records reconciliation observation');

select is((select status from public.payments where id=current_setting('selat.reconcile.payment_1')::uuid),'pending','404 cannot fabricate failed or expired payment');

select ok((select reconcile_lease is null and reconcile_failures=1 and reconcile_after>clock_timestamp() and reconcile_outcome='not_found' from public.payments where id=current_setting('selat.reconcile.payment_1')::uuid),'404 clears lease and schedules backoff');

select is(public.payment_reconcile_finish(current_setting('selat.reconcile.payment_1')::uuid,'5a000000-0000-4000-8000-000000000009'::uuid,'verified')->>'code','RECONCILE_LEASE_LOST','finished lease cannot be reused');

select set_config('selat.reconcile.old_lease',(select reconcile_lease from public.payments where id=current_setting('selat.reconcile.payment_2')::uuid)::text,true);

update public.payments set reconcile_lease_until=clock_timestamp()-interval '1 second' where id=current_setting('selat.reconcile.payment_2')::uuid;

select is(jsonb_array_length(public.payment_reconcile_claim('5a000000-0000-4000-8000-000000000004'::uuid,6)->'claims'),1,'crashed worker lease is reclaimed');

select ok((select reconcile_lease from public.payments where id=current_setting('selat.reconcile.payment_2')::uuid)<>current_setting('selat.reconcile.old_lease')::uuid,'reclaimed lease has new token');

select is(public.payment_reconcile_finish(current_setting('selat.reconcile.payment_2')::uuid,current_setting('selat.reconcile.old_lease')::uuid,'verified')->>'code','RECONCILE_LEASE_LOST','stale worker cannot finish new lease');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.reconcile.payment_2')::uuid),'rec-txn-2',450000,'IDR','settlement','accept','bank_transfer')->'payment'->>'status','succeeded','trusted observation confirms payment');

select is((select status from public.bookings where id='59000000-0000-4000-8000-000000000002'::uuid),'confirmed','verified live payment confirms booking');

select is(public.payment_reconcile_finish(current_setting('selat.reconcile.payment_2')::uuid,(select reconcile_lease from public.payments where id=current_setting('selat.reconcile.payment_2')::uuid),'verified')->>'ok','true','successful observation completes lease');

select ok((select reconcile_failures=0 and reconcile_after>clock_timestamp()+interval '23 hours' from public.payments where id=current_setting('selat.reconcile.payment_2')::uuid),'terminal attempt gets slow follow-up');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.reconcile.payment_2')::uuid),'rec-txn-2',450000,'IDR','deny','accept','bank_transfer')->'payment'->>'reconciliation_reason','PROVIDER_REVERSAL','documented settlement reversal flags review');

select is((select status from public.payments where id=current_setting('selat.reconcile.payment_2')::uuid),'succeeded','reversal does not erase recorded payment success');

select is((select status from public.bookings where id='59000000-0000-4000-8000-000000000002'::uuid),'confirmed','reversal cannot silently release unit');

update public.payments set expires_at=clock_timestamp()-interval '25 hours' where id=current_setting('selat.reconcile.payment_3')::uuid;

update public.bookings set expires_at=created_at+interval '1 microsecond' where id='59000000-0000-4000-8000-000000000003'::uuid;

select is(public.payment_reconcile_finish(current_setting('selat.reconcile.payment_3')::uuid,(select reconcile_lease from public.payments where id=current_setting('selat.reconcile.payment_3')::uuid),'not_found')->>'ok','true','overdue unresolved attempt is processed');

select ok((select status='pending' and reconciliation_reason='UNRESOLVED_AFTER_DEADLINE' and reconcile_after>clock_timestamp()+interval '23 hours' from public.payments where id=current_setting('selat.reconcile.payment_3')::uuid),'old 404 is flagged, remains pending, and polls daily');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.reconcile.payment_3')::uuid),'rec-txn-3',450000,'IDR','settlement','accept','bank_transfer')->'payment'->>'status','succeeded','later verified success is still recorded');

select is((select status from public.bookings where id='59000000-0000-4000-8000-000000000003'::uuid),'expired','late settlement cannot resurrect expired hold');

select ok((select reconciliation_reason is not null from public.payments where id=current_setting('selat.reconcile.payment_3')::uuid),'late settlement preserves review flag');

update public.payments set reconcile_after=clock_timestamp()-interval '1 minute' where id=current_setting('selat.reconcile.payment_1')::uuid;

select vault.create_secret('http://kong:8000/functions/v1/payment-reconcile','selat_payment_reconcile_url');

select vault.create_secret(repeat('a',64),'selat_payment_reconcile_secret');

select set_config('selat.reconcile.request_id',public.payment_reconcile_dispatch()::text,true);

select ok(current_setting('selat.reconcile.request_id')::bigint>0,'configured dispatch enqueues pg_net request');

select ok((select headers->>'X-Selat-Signature'=encode(extensions.hmac(convert_to('selat-reconcile-v1:'||(headers->>'X-Selat-Time')||':'||(headers->>'X-Selat-Nonce'),'UTF8'),decode(repeat('a',64),'hex'),'sha256'),'hex')
 and headers::text not like '%'||repeat('a',64)||'%' from net.http_request_queue where id=current_setting('selat.reconcile.request_id')::bigint),'queue contains valid signature, never shared secret');

select is(public.payment_note_webhook(current_setting('selat.reconcile.payment_2')::uuid)->>'ok','true','verified webhook delivery can be recorded');
select is(public.payment_note_webhook(current_setting('selat.reconcile.payment_2')::uuid)->>'ok','true','duplicate delivery remains observable');
select ok((select webhook_verified_count=2 and webhook_verified_at is not null and status='succeeded' from public.payments
 where id=current_setting('selat.reconcile.payment_2')::uuid),'delivery counter does not change payment success');
select ok(not has_function_privilege('authenticated','public.payment_note_webhook(uuid)','execute')
 and not has_column_privilege('authenticated','public.payments','webhook_verified_count','select'),'webhook observability is private');

select ok(exists(select 1 from public.payment_reconcile_dispatches where request_id=current_setting('selat.reconcile.request_id')::bigint),
 'dispatch request ID retained for HTTP response correlation');
select ok(not has_table_privilege('authenticated','public.payment_reconcile_dispatches','select'),
 'dispatch evidence not accessible to customers');

-- Rollback prevents pg_net from dispatching the fixture request.

select * from finish();

rollback;
