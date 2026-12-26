-- 2026-12-26 WHAT A RECONCILE READS, IN ONE CALL (docs/invariants/server-quota.md; docs/invariants/sync-and-accounts.md,
-- "Sync by rows").
--
-- A reconcile made four reads: account_logout, scheduler_entity, history_unit and device_active_session. In a heavy month on
-- three accounts, with the History Units of every device, they took the egress to 678 MB for the 512 MB the app allows
-- itself: four times the headers of an answer, and each row with the names of its columns, longer than what many of them
-- hold. This one function answers the four, each row as an array of its values, grouped under what the rows share:
--
--   { "l": <account_logout.logout_at, epoch ms>,
--     "e": { "r": <highest revision read>, "n": <rows read>, "g": [[kind, [[entity_id, payload|null, edited_at|null], ...]], ...] },
--     "h": { "r", "n", "g": [[device_id, category, [[device_seq, flags, unit_window|null, delta(, time_millis, chrono_id)], ...]], ...] },
--     "s": { "r", "n", "g": [[device_id, [[start_ms, end_ms, updated_at, kind], ...]], ...] } }
--
-- A part with nothing in it is left out. A deleted row has a null payload. flags: 1 tainted, 2 undone, 4 dropped. A unit's
-- number says its date (device_seq = time_millis * 1000 + chrono_id), which is sent only where it does not. A page is
-- p_limit rows of entities and of units: "n" at the limit says to ask again from "r".
--
-- All of it is read in ONE snapshot (one statement): a device sends its units before its rows, so of every row read here
-- the units it comes from are here too, or were read before.
--
-- SECURITY INVOKER: the row-level policies of the four tables apply, as to the reads it stands for. Nothing is written, no
-- table changes, and a build from before this one goes on reading the tables themselves. Idempotent.

create or replace function public.pull_account(
    p_device_id     text,
    p_entity_since  bigint,
    p_history_since bigint default null,   -- null: no units asked for
    p_full          boolean default false, -- every device's live rows, no tombstone (a device that no longer trusts its cursor)
    p_session_since bigint default null,   -- the sessions written after this revision; or, where null,
    p_session_from  bigint default null,   -- those ending at or after this instant; both null: none asked for
    p_limit         integer default 1000
) returns json
language sql stable security invoker set search_path = public as $$
    with e as (
        select x.kind, x.entity_id, case when x.deleted then null else x.payload end as payload, x.edited_at, x.revision
        from public.scheduler_entity x
        where x.user_id = auth.uid() and x.revision > p_entity_since
          and case when p_full then not x.deleted else x.device_id <> p_device_id end
        order by x.revision limit p_limit
    ), h as (
        select x.device_id, x.category, x.device_seq, x.time_millis, x.chrono_id, x.unit_window, x.delta, x.revision,
               x.tainted::int + 2 * x.undone::int + 4 * x.dropped::int as flags
        from public.history_unit x
        where x.user_id = auth.uid() and x.revision > p_history_since and x.device_id <> p_device_id
        order by x.revision limit p_limit
    ), s as (
        select x.device_id, x.start_ms, x.end_ms, x.updated_at, x.kind, x.revision
        from public.device_active_session x
        where x.user_id = auth.uid()
          and case when p_session_since is not null then x.revision > p_session_since else x.end_ms >= p_session_from end
          -- its app sessions, and the rows of its OS record and of its actions, whose id goes on from its own
          and not starts_with(x.device_id, p_device_id)
    )
    -- (json_strip_nulls takes out the fields that are null, never the nulls of an array, and the blanks between values)
    select json_strip_nulls(json_build_object(
        'l', (select floor(extract(epoch from date_trunc('milliseconds', x.logout_at)) * 1000 + 0.5)::bigint
              from public.account_logout x where x.user_id = auth.uid()),
        'e', (select json_build_object('r', max(g.r), 'n', sum(g.n), 'g', json_agg(json_build_array(g.kind, g.rows)))
              from (select e.kind, max(e.revision) as r, count(*) as n,
                           json_agg(json_build_array(e.entity_id, e.payload, e.edited_at) order by e.revision) as rows
                    from e group by e.kind) g
              having count(*) > 0),
        'h', (select json_build_object('r', max(g.r), 'n', sum(g.n), 'g', json_agg(json_build_array(g.device_id, g.category, g.rows)))
              from (select h.device_id, h.category, max(h.revision) as r, count(*) as n,
                           json_agg(case when h.device_seq = h.time_millis * 1000 + h.chrono_id
                                         then json_build_array(h.device_seq, h.flags, h.unit_window, h.delta)
                                         else json_build_array(h.device_seq, h.flags, h.unit_window, h.delta, h.time_millis, h.chrono_id)
                                    end order by h.revision) as rows
                    from h group by h.device_id, h.category) g
              having count(*) > 0),
        's', (select json_build_object('r', max(g.r), 'n', sum(g.n), 'g', json_agg(json_build_array(g.device_id, g.rows)))
              from (select s.device_id, max(s.revision) as r, count(*) as n,
                           json_agg(json_build_array(s.start_ms, s.end_ms, s.updated_at, s.kind) order by s.start_ms) as rows
                    from s group by s.device_id) g
              having count(*) > 0)
    ))
$$;

revoke all on function public.pull_account(text, bigint, bigint, boolean, bigint, bigint, integer) from public, anon;
grant execute on function public.pull_account(text, bigint, bigint, boolean, bigint, bigint, integer) to authenticated;
