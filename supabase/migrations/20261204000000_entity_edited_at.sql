-- 2026-12-04 THE NEWER EDIT WINS A MERGE (docs/invariants/sync-and-accounts.md § Conflicts are MERGED, ADR 0018 stage 6).
--
-- `docs/scheduler/scheduler_requirements.md`: "Where edits contradict each other, directly or through the rules, the newer
-- one wins." The merge resolved a conflict as "the remote wins" whatever the dates, because a row carried none. Each entity
-- row now carries the date its writer made the edit (`edited_at`, epoch milliseconds on the writer's clock corrected by
-- this server's Date header): eight bytes a row. A write that does not know it (a row re-sealed, a re-send after a lost
-- answer, a build before this one) leaves the date the row had. Null on every row written before: the merge keeps its
-- older rules there. Idempotent.

alter table public.scheduler_entity add column if not exists edited_at bigint;

create or replace function public.keep_entity_edited_at() returns trigger
language plpgsql as $$
begin
    if new.edited_at is null then
        new.edited_at := old.edited_at;
    end if;
    return new;
end
$$;

drop trigger if exists scheduler_entity_keep_edited_at on public.scheduler_entity;
create trigger scheduler_entity_keep_edited_at
    before update on public.scheduler_entity
    for each row execute function public.keep_entity_edited_at();
