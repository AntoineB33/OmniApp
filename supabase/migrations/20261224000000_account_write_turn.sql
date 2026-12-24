-- 2026-12-24 A DEVICE WRITES ONLY OVER WHAT IT HAS READ, AND THE DEVICES OF AN ACCOUNT WRITE ONE AT A TIME
-- (docs/invariants/sync-and-accounts.md, "Sync by rows").
--
-- `docs/scheduler/scheduler_requirements.md`: "The line is computed from all the user's edits, kept in the order they were
-- made"; "Where edits contradict each other ... the newer one wins." A device pulls the rows the others wrote, merges them
-- with its own, then writes what differs. Two devices that sync in the same instant (both back online at once, say) each
-- pulled before the other wrote: the account then held some rows of one and some of the other, a merge of neither -- two
-- blocks over one another, an edit gone under an older one.
--
-- A device now says the last revision it has read (header `X-Seen-Revision`) and who it is (`X-Device-Id`), and its rows are
-- refused with a 409 where another device's is newer: it pulls again, merges and writes again. The writes of one account
-- wait for one another (an advisory lock held to the end of the transaction), so of two at once the second sees the first's
-- -- and a revision taken first is seen first: a device that reads up to a revision has not missed a lower one still on its
-- way. The history units wait their turn too, for that alone.
--
-- A build before this one sends no header and is not refused. The server's own jobs have no user and are not looked at. A row
-- that names no device is one no pull returns (`device_id=neq.`): it refuses nothing.
--
-- Cost: no row, no column; the check reads the index (user_id, revision) from the revision the device has read. Idempotent.

create or replace function public.take_write_turn() returns trigger
language plpgsql security definer set search_path = public as $$
declare
    writer  uuid := auth.uid();
    headers json := nullif(current_setting('request.headers', true), '')::json;
    seen    bigint;
begin
    if writer is null then
        return null;
    end if;
    perform pg_advisory_xact_lock(hashtextextended('account_write/' || writer::text, 0));
    seen := nullif(headers ->> 'x-seen-revision', '')::bigint;
    if seen is not null and exists (
        select 1 from public.scheduler_entity e
        where e.user_id = writer and e.revision > seen and e.device_id <> (headers ->> 'x-device-id')
    ) then
        -- PostgREST answers a code PTnnn with the status nnn.
        raise exception 'another device wrote rows this one has not read' using errcode = 'PT409';
    end if;
    return null;
end
$$;

drop trigger if exists scheduler_entity_turn on public.scheduler_entity;
create trigger scheduler_entity_turn
    before insert on public.scheduler_entity
    for each statement execute function public.take_write_turn();

drop trigger if exists history_unit_turn on public.history_unit;
create trigger history_unit_turn
    before insert or update on public.history_unit
    for each statement execute function public.take_write_turn();
