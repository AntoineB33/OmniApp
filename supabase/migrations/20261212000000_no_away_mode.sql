-- "I'm away" is gone (docs/scheduler/scheduler_requirements.md, 2026-12-12: a device locked or unlocked is only shown,
-- and the button that replaces it, "ping this time", only places a "user action" at the current time). So the account has
-- no mode 3: nothing sets the flag any more, and a flag left on would keep the third pass of the cron pushing.
--
-- The end-of-break push is unchanged: passes (a) and (b) of `tick_pause_cues`, and `pause-cue` at a clean lock.
--
-- `publish_break_rules` and `screen_break_rule`, read by that third pass alone, stay for the apps not updated yet, which
-- still call it; an updated one does not (one request less at every change of the breaks).
--
-- DEPLOY SURFACE: Supabase (scripts/deploy-supabase.bat). In either order with the apps: an older app's away calls are
-- best-effort.

delete from public.screen_break_rule;

create or replace function public.publish_presence(p_device_id text)
returns integer language plpgsql as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null then
        raise exception 'publish_presence requires an authenticated session';
    end if;

    insert into public.device_heartbeat as h (user_id, device_id, beat_at)
    values (uid, p_device_id, now())
    on conflict (user_id, device_id) do update set beat_at = now();

    insert into public.data_payload_sent as c (user_id, data_payload_sent, updated_at)
    values (uid, false, now())
    on conflict (user_id) do update set data_payload_sent = false, updated_at = now();

    return public.tick_seconds_for(uid);
end;
$$;

create or replace function public.tick_pause_cues()
returns void language plpgsql security definer as $$
declare
    r record;
begin
    -- (a) Idle accounts that are unclaimed AND had a break OVERDUE at the last beat -> let e1 decide/claim/push.
    for r in
        select h.user_id
          from public.device_heartbeat h
         group by h.user_id
        having max(h.beat_at) <= now() - make_interval(secs => 2 * public.tick_seconds_for(h.user_id))
           and exists (
               select 1 from public.data_payload_sent c
                where c.user_id = h.user_id and not c.data_payload_sent)
           and not public.account_is_sleeping(h.user_id)
           and exists (select 1 from public.overdue_break_at_last_beat(h.user_id))
    loop
        perform public.omni_edge_push(jsonb_build_object(
            'user_id', r.user_id, 'device_id', '*', 'action', 'evaluate'));
    end loop;

    -- (b) An account that became active again while a pushed cue is still in the future -> cancel it.
    for r in
        select s.user_id
          from public.pause_cue_schedule s
         where s.pushed_at is not null
           and s.due_at > now()
           and exists (
               select 1 from public.device_heartbeat h
                where h.user_id = s.user_id
                  and h.beat_at > now() - make_interval(secs => 2 * public.tick_seconds_for(s.user_id)))
    loop
        perform public.omni_edge_push(jsonb_build_object(
            'user_id', r.user_id, 'device_id', '*', 'action', 'cancel'));
        delete from public.pause_cue_schedule where user_id = r.user_id;
    end loop;

end;
$$;

create or replace function public.device_presence_unique_owner()
returns trigger language plpgsql security definer as $$
declare
    evicted uuid[];
    u       uuid;
begin
    with dropped as (
        delete from public.device_heartbeat
         where device_id = new.device_id and user_id <> new.user_id
        returning user_id
    )
    select coalesce(array_agg(distinct user_id), '{}'::uuid[]) into evicted from dropped;

    foreach u in array evicted loop
        if not exists (select 1 from public.device_heartbeat h where h.user_id = u) then
            delete from public.device_break where user_id = u;
            delete from public.data_payload_sent where user_id = u;
            delete from public.screen_break_rule where user_id = u;
        end if;
    end loop;
    return new;
end;
$$;

drop function if exists public.claim_mode3_break_cue(uuid);
drop function if exists public.mode3_break_window_at(uuid);
drop function if exists public.away_spans(bigint, bigint);
drop function if exists public.account_in_mode3(uuid);
drop function if exists public.account_any_device_away(uuid);
drop function if exists public.sync_device_away(text, boolean);
drop function if exists public.open_away_span(uuid);
drop table if exists public.away_span;
drop table if exists public.device_away;
