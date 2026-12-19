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
  if (select count(*) from public.scam_reports where reporter = new.reporter and created_at > now() - interval '1 day') >= 5 then
    raise exception 'too many reports today';
  end if;
  return new;
end $$;

drop trigger if exists limit_reports on public.scam_reports;
create trigger limit_reports before insert on public.scam_reports
  for each row execute function public.limit_reports();

-- Fake-report defence: accounts are free and anonymous, so a report only counts once the reporting install is a day old
-- (a batch of fresh accounts can't push a number over the line at once). The app also treats 1-2 reports as a hint;
-- only 3 or more distinct installs hold a payment.
create or replace function public.report_count(p_kind text, p_hash text) returns integer
language sql stable security definer set search_path = '' as $$
  select count(distinct r.reporter)::int from public.scam_reports r
  join auth.users u on u.id = r.reporter
  where r.kind = p_kind and r.value_hash = p_hash and r.created_at > now() - interval '180 days'
    and u.created_at < now() - interval '1 day';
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

-- Alerts for the trusted person. The phone encrypts each alert (AES-GCM) with a key derived from the pairing
-- secret, so this table holds only ciphertext. pair_id is a hash of the secret: only paired devices can compute it.
create table if not exists public.pair_alerts (
  id bigint generated always as identity primary key,
  pair_id text not null check (pair_id ~ '^[0-9a-f]{64}$'),
  iv text not null check (length(iv) between 8 and 40),
  data text not null check (length(data) <= 4000),
  sender uuid not null default auth.uid(),
  created_at timestamptz not null default now()
);
create index if not exists pair_alerts_pair on public.pair_alerts (pair_id, created_at desc);
alter table public.pair_alerts enable row level security;
drop policy if exists "post as yourself" on public.pair_alerts;
create policy "post as yourself" on public.pair_alerts for insert to authenticated with check (sender = (select auth.uid()));
-- No select policy: reading goes through pair_alerts_for(), which needs the pair id.

create or replace function public.pair_alerts_for(p_pair text)
returns table (iv text, data text, created_at timestamptz)
language sql stable security definer set search_path = public as $$
  select iv, data, created_at from pair_alerts
  where pair_id = p_pair and created_at > now() - interval '7 days'
  order by created_at desc limit 60
$$;
grant execute on function public.pair_alerts_for(text) to anon, authenticated;

create or replace function public.limit_pair_alerts() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  -- Counted per link, so a signed-in computer can never use up the trusted person's alerts.
  if (select count(*) from pair_alerts where sender = new.sender and pair_id = new.pair_id and created_at > now() - interval '1 day') >= 100 then
    raise exception 'daily alert limit';
  end if;
  return new;
end $$;
drop trigger if exists limit_pair_alerts on public.pair_alerts;
create trigger limit_pair_alerts before insert on public.pair_alerts for each row execute function public.limit_pair_alerts();
