-- Thehro community scam reports. Run in the Supabase SQL editor.
-- Only SHA-256 hashes of UPI IDs / phone numbers are stored. Nobody can list reports or see who reported;
-- apps can only ask "how many different people reported this hash in the last 180 days".

create table if not exists public.scam_reports (
  id bigint generated always as identity primary key,
  kind text not null check (kind in ('upi', 'phone')),
  value_hash text not null check (value_hash ~ '^[0-9a-f]{64}$'),
  reporter uuid not null default auth.uid(),
  created_at timestamptz not null default now(),
  unique (reporter, kind, value_hash)
);

alter table public.scam_reports enable row level security;

drop policy if exists "report as yourself" on public.scam_reports;
create policy "report as yourself" on public.scam_reports
  for insert to authenticated with check (reporter = (select auth.uid()));
-- No select, update or delete policies: rows cannot be read or changed through the API.

create or replace function public.limit_reports() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if (select count(*) from public.scam_reports where reporter = new.reporter and created_at > now() - interval '1 day') >= 20 then
    raise exception 'too many reports today';
  end if;
  return new;
end $$;

drop trigger if exists limit_reports on public.scam_reports;
create trigger limit_reports before insert on public.scam_reports
  for each row execute function public.limit_reports();

create or replace function public.report_count(p_kind text, p_hash text) returns integer
language sql stable security definer set search_path = '' as $$
  select count(distinct reporter)::int from public.scam_reports
  where kind = p_kind and value_hash = p_hash and created_at > now() - interval '180 days';
$$;

revoke all on function public.report_count(text, text) from public;
revoke all on function public.limit_reports() from public, anon, authenticated;
grant execute on function public.report_count(text, text) to anon, authenticated;
