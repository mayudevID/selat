begin;

select plan(51);

insert into auth.users(id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at) values
 ('55000000-0000-4000-8000-000000000001'::uuid,'authenticated','authenticated','pay-a@selat.invalid','',now(),now(),now()),
 ('55000000-0000-4000-8000-000000000002'::uuid,'authenticated','authenticated','pay-b@selat.invalid','',now(),now(),now());

insert into public.bookings(id,booking_number,user_id,car_unit_id,pickup_at,return_at,rental_days,daily_rate_snapshot,rental_amount,total_amount,status,created_at,expires_at)
select ('56000000-0000-4000-8000-'||lpad(n::text,12,'0'))::uuid,'PG-PAY-'||n,'55000000-0000-4000-8000-000000000001'::uuid,
 '40000000-0000-4000-8000-000000000001',now()+make_interval(days=>n*2),now()+make_interval(days=>n*2+1),
 1,450000,450000,450000,'pending_payment',now()-interval '1 second',
 case when n=8 then now()+interval '2 minutes' else now()+interval '15 minutes' end
from generate_series(1,10) n;

select ok(has_function_privilege('service_role','public.payment_prepare(uuid,uuid)','execute')
 and has_function_privilege('service_role','public.payment_apply_verified(text,text,bigint,text,text,text,text)','execute'),
 'service role can execute trusted payment RPCs');

select ok(not has_function_privilege('authenticated','public.payment_prepare(uuid,uuid)','execute')
 and not has_function_privilege('authenticated','public.payment_record_checkout(uuid,text,text)','execute')
 and not has_function_privilege('authenticated','public.payment_get_owned(uuid,uuid)','execute')
 and not has_function_privilege('authenticated','public.payment_apply_verified(text,text,bigint,text,text,text,text)','execute')
 and not has_function_privilege('anon','public.payment_apply_verified(text,text,bigint,text,text,text,text)','execute'),
 'customers cannot execute trusted RPCs');

select ok(not has_column_privilege('authenticated','public.payments','checkout_token','select')
 and not has_column_privilege('authenticated','public.payments','checkout_url','select')
 and not has_column_privilege('authenticated','public.payments','provider_order_id','select'),
 'checkout capabilities and order identifiers are private');

select is(public.payment_prepare('55000000-0000-4000-8000-000000000002'::uuid,'56000000-0000-4000-8000-000000000001'::uuid)->>'code','BOOKING_NOT_FOUND','cross-user prepare denied');

select is(public.payment_get_owned('55000000-0000-4000-8000-000000000002'::uuid,'56000000-0000-4000-8000-000000000001'::uuid)->>'code','BOOKING_NOT_FOUND','cross-user status denied');

select is(public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000008'::uuid)->>'code','INSUFFICIENT_HOLD_TIME','short remaining hold cannot create a Snap attempt');

select is(public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000001'::uuid)->>'should_create','true','first attempt claims provider creation');

select set_config('selat.pay.attempt_1',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000001'::uuid)->'payment'->>'payment_id',true);

select is(public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000001'::uuid)->>'should_create','false','repeated prepare does not claim external creation');

select is(public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000001'::uuid)->'payment'->>'payment_id',current_setting('selat.pay.attempt_1')::uuid::text,'repeated prepare returns same attempt');

select is((select count(*)::integer from public.payments where booking_id='56000000-0000-4000-8000-000000000001'::uuid),1,'one open attempt');

select is((select amount from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),450000::bigint,'price from immutable booking snapshot');

select ok((select p.expires_at < b.expires_at from public.payments p join public.bookings b on b.id=p.booking_id where p.id=current_setting('selat.pay.attempt_1')::uuid),'provider deadline precedes booking deadline');

select is(public.payment_record_checkout(current_setting('selat.pay.attempt_1')::uuid,'fake-token','https://invalid.test/fake-token')->>'code','INVALID_CHECKOUT','unsafe checkout URL rejected');

select is(public.payment_record_checkout(current_setting('selat.pay.attempt_1')::uuid,'fake-token','https://app.sandbox.midtrans.com/snap/v3/redirection/fake-token')->'payment'->>'checkout_state','ready','trusted token saved');

select is(public.payment_record_checkout(current_setting('selat.pay.attempt_1')::uuid,null,null)->'payment'->>'checkout_state','ready','lost-response marker does not erase ready token');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),'txn-1',450000,'IDR','pending','accept','bank_transfer')->'payment'->>'status','pending','pending observation not success');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000001'::uuid),'pending_payment','pending observation does not confirm');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),'txn-1',450000,'IDR','settlement','accept','bank_transfer')->'payment'->>'status','succeeded','verified settlement records success');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000001'::uuid),'confirmed','verified live payment confirms booking atomically');

select ok((select paid_at is not null from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),'paid timestamp persisted');

select set_config('selat.pay.paid',(select paid_at::text from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),true);

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),'txn-1',450000,'IDR','settlement','accept','bank_transfer')->'payment'->>'status','succeeded','duplicate settlement idempotent');

select is((select paid_at::text from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),current_setting('selat.pay.paid'),'duplicate success preserves paid timestamp');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),'txn-1',450000,'IDR','pending','accept','bank_transfer')->'payment'->>'status','succeeded','stale pending cannot downgrade success');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_1')::uuid),'txn-1',450000,'IDR','refund','accept','bank_transfer')->'payment'->>'reconciliation_reason','PROVIDER_REVERSAL','refund observation requires review');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000001'::uuid),'confirmed','refund does not automatically release confirmed unit');

select set_config('selat.pay.attempt_2',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000002'::uuid)->'payment'->>'payment_id',true);

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_2')::uuid),'txn-2',1,'IDR','settlement','accept','bank_transfer')->>'code','PROVIDER_MISMATCH','wrong amount rejected');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000002'::uuid),'pending_payment','wrong amount cannot confirm');

select is(public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000002'::uuid)->>'code','PAYMENT_REVIEW_REQUIRED','review blocks new checkout');

select set_config('selat.pay.attempt_3',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000003'::uuid)->'payment'->>'payment_id',true);

update public.bookings set expires_at=created_at+interval '1 microsecond' where id='56000000-0000-4000-8000-000000000003'::uuid;

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_3')::uuid),'txn-3',450000,'IDR','settlement','accept','bank_transfer')->'payment'->>'status','succeeded','late verified payment recorded');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000003'::uuid),'expired','late payment cannot resurrect hold');

select is((select reconciliation_reason from public.payments where id=current_setting('selat.pay.attempt_3')::uuid),'BOOKING_NO_LONGER_PAYABLE','late payment marked for review');

select set_config('selat.pay.attempt_4',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000004'::uuid)->'payment'->>'payment_id',true);

update public.bookings set status='cancelled',cancelled_at=clock_timestamp() where id='56000000-0000-4000-8000-000000000004'::uuid;

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_4')::uuid),'txn-4',450000,'IDR','settlement','accept','bank_transfer')->'payment'->>'status','succeeded','payment after cancellation recorded');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000004'::uuid),'cancelled','payment after cancel cannot resurrect');

select set_config('selat.pay.attempt_5',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000005'::uuid)->'payment'->>'payment_id',true);

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_5')::uuid),'txn-5',450000,'IDR','deny','accept','bank_transfer')->'payment'->>'status','failed','verified denial closes attempt');

select is(public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000005'::uuid)->>'should_create','true','verified terminal failure allows new attempt');

select is((select count(*)::integer from public.payments where booking_id='56000000-0000-4000-8000-000000000005'::uuid),2,'retry creates a distinct attempt');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_5')::uuid),'txn-5',450000,'IDR','settlement','accept','bank_transfer')->'payment'->>'reconciliation_reason','SUCCESS_AFTER_TERMINAL_PAYMENT','old denied attempt later paid requires review');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000005'::uuid),'pending_payment','success after terminal attempt does not confirm');

select set_config('selat.pay.attempt_6',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000006'::uuid)->'payment'->>'payment_id',true);

select is(public.payment_record_checkout(current_setting('selat.pay.attempt_6')::uuid,null,null)->'payment'->>'checkout_state','unknown','uncertain checkout stays persisted');

select is(public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000006'::uuid)->>'should_create','false','uncertain checkout never generates a second order');

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_6')::uuid),'txn-6',450000,'IDR','capture','challenge','bank_transfer')->'payment'->>'status','pending','fraud challenge not paid');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000006'::uuid),'pending_payment','fraud challenge cannot confirm');

select set_config('selat.pay.attempt_7',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000007'::uuid)->'payment'->>'payment_id',true);

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_7')::uuid),'txn-1',450000,'IDR','settlement','accept','bank_transfer')->>'code','PROVIDER_MISMATCH','provider transaction ID cannot be reused across bookings');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000007'::uuid),'pending_payment','duplicate transaction cannot confirm second booking');

select set_config('selat.pay.attempt_9',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000009'::uuid)->'payment'->>'payment_id',true);

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_9')::uuid),'txn-9',450000,'IDR','settlement',null,'bank_transfer')->'payment'->>'status','succeeded','settlement without optional fraud status is accepted');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000009'::uuid),'confirmed','valid settlement confirms');

select set_config('selat.pay.attempt_10',public.payment_prepare('55000000-0000-4000-8000-000000000001'::uuid,'56000000-0000-4000-8000-000000000010'::uuid)->'payment'->>'payment_id',true);

select is(public.payment_apply_verified((select provider_order_id from public.payments where id=current_setting('selat.pay.attempt_10')::uuid),'txn-10',450000,'USD','settlement','accept','bank_transfer')->>'code','PROVIDER_MISMATCH','currency mismatch rejected');

select is((select status from public.bookings where id='56000000-0000-4000-8000-000000000010'::uuid),'pending_payment','currency mismatch cannot confirm');

set local role authenticated;
select set_config('request.jwt.claim.sub','55000000-0000-4000-8000-000000000001'::uuid::text,true);

select throws_ok('select public.payment_prepare(''55000000-0000-4000-8000-000000000001''::uuid,''56000000-0000-4000-8000-000000000001''::uuid)','42501',null,'authenticated cannot claim payment');

select throws_ok('update public.payments set status=''succeeded''','42501',null,'authenticated cannot write payment status');

select throws_ok('select checkout_token from public.payments','42501',null,'authenticated cannot read checkout token directly');

select * from finish();

rollback;
