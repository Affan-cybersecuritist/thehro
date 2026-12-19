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

-- AI quota: each install gets 100 AI checks a day and everyone together 1000, so mass sign-ups cannot drain the free AI keys.
create table if not exists public.ai_usage (
  day date not null default current_date,
  user_id uuid not null,
  n int not null default 0,
  primary key (day, user_id)
);
alter table public.ai_usage enable row level security; -- no policies: only take_ai_quota() touches it

create or replace function public.take_ai_quota() returns boolean
language plpgsql security definer set search_path = public as $$
declare mine int; total int;
begin
  if auth.uid() is null then return false; end if;
  select coalesce(sum(n), 0) into total from ai_usage where day = current_date;
  if total >= 1000 then return false; end if;
  insert into ai_usage (day, user_id, n) values (current_date, auth.uid(), 1)
    on conflict (day, user_id) do update set n = ai_usage.n + 1
    returning n into mine;
  return mine <= 100;
end $$;
revoke all on function public.take_ai_quota() from public, anon;
grant execute on function public.take_ai_quota() to authenticated;
