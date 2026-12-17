# Booking lifecycle — local operations

Phase 6C menggunakan PostgreSQL/Supabase Cron, bukan Android background service. Instalasi dilakukan oleh forward migration. Jangan menjalankan reset pada active development stack.

## Apply local migration

```bash
supabase migration list --local
supabase migration up --local
```

Jalankan dari root Selat dengan Local Supabase aktif. Pastikan latest Database CI lulus dahulu. Gunakan akun administrator Studio SQL Editor untuk monitoring, bukan publishable key/customer JWT.

## Monitor job

```sql
select jobid, jobname, schedule, active, command
from cron.job
where jobname in ('selat-expire-pending-bookings', 'selat-booking-cron-log-retention');

select j.jobname, r.status, r.start_time, r.end_time, r.return_message
from cron.job_run_details r
join cron.job j using (jobid)
where j.jobname = 'selat-expire-pending-bookings'
order by r.start_time desc
limit 20;

select count(*) as due_pending
from public.bookings
where status = 'pending_payment'
  and expires_at <= clock_timestamp();
```

Satu job berjalan setiap menit, maksimal 500 due rows per run. Jika backlog meningkat atau job gagal, investigasi scheduler/database logs dan lock contention. Inline allocation expiry tetap berlaku; jangan menghapus atau melemahkan exclusion constraint.

## Pause/resume for maintenance

```sql
select cron.alter_job(job_id := jobid, active := false)
from cron.job where jobname = 'selat-expire-pending-bookings';

select cron.alter_job(job_id := jobid, active := true)
from cron.job where jobname = 'selat-expire-pending-bookings';
```

Jangan drop extension karena dapat menghapus job lain. Scheduler tetap perlu diaktifkan kembali setelah maintenance.

## Disposable CI tests

Database CI menjalankan pgTAP dengan job aktif, kemudian pause named job agar existing fixtures tidak berlomba dengan scheduler. Actual scheduler suite mengaktifkan kembali job dan menunggu actual committed expiry + successful run log, lalu menguji expiry/cancellation race. Script memerlukan local-only endpoint, SELAT_DISPOSABLE_SUPABASE=1, dan fixed disposable Docker project selat-local. Jangan menjalankannya terhadap active user stack. Android CI menjalankan actual Kotlin HTTP contract dengan Auth-issued customer JWT pada stack terpisah. Tidak ada service-role secret pada APK.

Referensi resmi: https://supabase.com/docs/guides/cron/install dan https://supabase.com/docs/guides/cron/quickstart.
