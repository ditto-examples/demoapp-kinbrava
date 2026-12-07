-- duel.sql: frame pacing of the Cocos player's GL SurfaceView in a Perfetto trace (tools/perf/duel-window.sh).
--
--   build/perf/tools/trace_processor -q tools/perf/duel.sql build/perf/<label>.pftrace
--
-- The Cocos scene draws on a SurfaceView from its GLThread. Its buffers carry no vsync id, so SurfaceFlinger's
-- FrameTimeline (actual_frame_timeline_slice) has no row for them; the app's HWUI timeline and gfxinfo see none either.
-- What is there: SurfaceFlinger's counter "BufferTX - <layer>" for the SurfaceView's BLAST layer, which goes up when the
-- app queues a buffer and down when SurfaceFlinger latches one (one latch = one new frame on screen, at the next
-- vsync), and the GLThread's onDrawFrame / eglSwapBuffers slices.
--   screen gap       = a latch-to-latch gap of at least 1.5 x the app's frame interval (the most common gap, snapped
--                      to whole vsyncs), as a % of the gaps; frames skipped = the frames those gaps skipped. The queue
--                      holds about two frames, so an app frame up to ~2 intervals late never shows as a gap here;
--   app frame        = onDrawFrame + its eglSwapBuffers, without the two buffer-queue waits; "over" = longer than one
--                      interval: the app-side missed deadline (the G1 number); also its CPU (Running) and wall time;
--   latency          = per drawn revision, from the rr.updToDrawUs / rr.tickToDrawUs / rr.hubRx app counters (see the last section);
--   queue to latch   = how long a queued buffer waited for SurfaceFlinger (FIFO: the n-th latch after its queue, n the
--                      count it raised the counter to). Drawn to on screen is about this plus one vsync.

drop table if exists dw_layer;
create perfetto table dw_layer as
select t.id track_id, t.name from counter_track t
where t.name glob 'BufferTX - *SurfaceView?com.ditto.runeraid.player/*'
order by (select count(*) from counter c where c.track_id = t.id) desc limit 1;

drop table if exists dw_tx;
create perfetto table dw_tx as
select c.ts, c.value v, c.value - lag(c.value) over (order by c.ts) dv from counter c
where c.track_id = (select track_id from dw_layer);

drop table if exists dw_vsync;
create perfetto table dw_vsync as
select coalesce(
  (select cast(c.value as int) from counter c join counter_track ct on c.track_id = ct.id
     where ct.name = 'VsyncPeriod' and c.value between 4e6 and 34e6 group by c.value order by count(*) desc limit 1),
  (select cast(round(1e9 / round(max(c.value))) as int) from counter c join counter_track ct on c.track_id = ct.id
     where ct.name = 'RenderRate' and c.value between 30 and 250),
  8333333) period_ns;

drop table if exists dw_latch;
create perfetto table dw_latch as
select ts, row_number() over (order by ts) j, ts - lag(ts) over (order by ts) gap from dw_tx where dv < 0;

drop table if exists dw_interval;
create perfetto table dw_interval as
with b as (select cast(round(gap / 1e6) as int) ms, count(*) n from dw_latch where gap is not null group by ms order by n desc limit 1)
select max(1, cast(round(ms * 1e6 / (select period_ns from dw_vsync)) as int)) * (select period_ns from dw_vsync) interval_ns from b;

select 'layer' section, (select name from dw_layer) layer, round((select period_ns from dw_vsync) / 1e6, 2) vsync_ms,
  round((select interval_ns from dw_interval) / 1e6, 2) app_interval_ms;

select 'screen' section, count(*) latches, round((max(ts) - min(ts)) / 1e9, 1) span_s,
  round(count(*) / max(1e-9, (max(ts) - min(ts)) / 1e9), 1) fps,
  sum(gap >= 1.5 * (select interval_ns from dw_interval)) gaps,
  round(100.0 * sum(gap >= 1.5 * (select interval_ns from dw_interval)) / max(1, count(gap)), 2) gaps_pct,
  sum(case when gap >= 1.5 * (select interval_ns from dw_interval)
      then cast(round(1.0 * gap / (select interval_ns from dw_interval)) as int) - 1 else 0 end) frames_skipped,
  round(max(gap) / 1e6, 1) max_gap_ms
from dw_latch;

-- The worst gaps, to line up with the input and the log.
select 'worst_gaps' section, ts, round(gap / 1e6, 1) gap_ms from dw_latch order by gap desc limit 8;

drop table if exists dw_gl;
create perfetto table dw_gl as
-- GLSurfaceView's render thread (the Cocos player is the only GLSurfaceView on screen; a wrapped ring buffer can lose
-- the process name, so the thread is found by its name and its onDrawFrame slices).
select s.id, s.ts, s.dur, s.name, tt.utid from slice s join thread_track tt on s.track_id = tt.id join thread t using(utid)
where t.name glob 'GLThread*' and s.name in ('onDrawFrame', 'eglSwapBuffers') and s.depth = 0;

-- One app frame: onDrawFrame and the eglSwapBuffers after it. Its own time leaves out the two buffer-queue waits
-- (dequeueBuffer inside onDrawFrame: no free buffer yet; waitForever inside the swap's queueBuffer), which are the queue
-- pushing back, not work. "Over" = longer than one frame interval: the app missed that frame's deadline, whether or not
-- the queued frames hid it on screen.
drop table if exists dw_app;
create perfetto table dw_app as
with f as (
  select d.id, d.ts, d.dur, d.utid,
    (select e.id from dw_gl e where e.name = 'eglSwapBuffers' and e.utid = d.utid and e.ts >= d.ts + d.dur order by e.ts limit 1) swap_id
  from dw_gl d where d.name = 'onDrawFrame'
)
select f.ts,
  f.dur + coalesce((select dur from slice where id = f.swap_id), 0) wall,
  f.dur - coalesce((select sum(x.dur) from descendant_slice(f.id) x where x.name = 'dequeueBuffer'), 0)
    + coalesce((select dur from slice where id = f.swap_id), 0)
    - coalesce((select sum(x.dur) from descendant_slice(f.swap_id) x where x.name = 'waitForever'), 0) own,
  (select coalesce(sum(min(st.ts + st.dur, f.ts + f.dur + coalesce((select dur from slice where id = f.swap_id), 0)) - max(st.ts, f.ts)), 0)
     from thread_state st where st.utid = f.utid and st.state = 'Running'
       and st.ts < f.ts + f.dur + coalesce((select dur from slice where id = f.swap_id), 0) and st.ts + st.dur > f.ts) cpu
from f;

select 'app_frames' section, count(*) frames,
  (select round(own / 1e6, 2) from (select own, row_number() over (order by own) rn, count(*) over () c from dw_app) where rn = cast(0.5 * c + 0.999 as int)) own_p50_ms,
  (select round(own / 1e6, 2) from (select own, row_number() over (order by own) rn, count(*) over () c from dw_app) where rn = cast(0.95 * c + 0.999 as int)) own_p95_ms,
  (select round(own / 1e6, 2) from (select own, row_number() over (order by own) rn, count(*) over () c from dw_app) where rn = cast(0.99 * c + 0.999 as int)) own_p99_ms,
  sum(own > (select interval_ns from dw_interval)) own_over,
  round(100.0 * sum(own > (select interval_ns from dw_interval)) / max(1, count(*)), 2) own_over_pct,
  (select round(cpu / 1e6, 2) from (select cpu, row_number() over (order by cpu) rn, count(*) over () c from dw_app) where rn = cast(0.5 * c + 0.999 as int)) cpu_p50_ms,
  (select round(cpu / 1e6, 2) from (select cpu, row_number() over (order by cpu) rn, count(*) over () c from dw_app) where rn = cast(0.99 * c + 0.999 as int)) cpu_p99_ms,
  round(100.0 * sum(cpu > (select interval_ns from dw_interval)) / max(1, count(*)), 2) cpu_over_pct,
  (select round(wall / 1e6, 2) from (select wall, row_number() over (order by wall) rn, count(*) over () c from dw_app) where rn = cast(0.99 * c + 0.999 as int)) wall_p99_ms,
  round(100.0 * sum(wall > (select interval_ns from dw_interval)) / max(1, count(*)), 2) wall_over_pct
from dw_app;

-- FIFO: a buffer queued when the counter rose to v is latched at the v-th latch after it.
drop table if exists dw_q2l;
create perfetto table dw_q2l as
with q as (select ts, cast(v as int) v, (select count(*) from dw_latch l where l.ts < x.ts) before from dw_tx x where dv > 0)
select q.ts, (select l.ts from dw_latch l where l.j = q.before + q.v) - q.ts d from q;

select 'queue_to_latch' section, count(d) n,
  (select round(d / 1e6, 2) from (select d, row_number() over (order by d) rn, count(*) over () c from dw_q2l where d is not null) where rn = cast(0.5 * c + 0.999 as int)) p50_ms,
  (select round(d / 1e6, 2) from (select d, row_number() over (order by d) rn, count(*) over () c from dw_q2l where d is not null) where rn = cast(0.95 * c + 0.999 as int)) p95_ms
from dw_q2l;

-- Update latency, per drawn revision in this window, from the app's trace counters. C++ sets, at each drawn revision,
-- rr.updToDrawUs when its source was a received update (the tournament duel: the match client applied a host message
-- on the main thread) or rr.tickToDrawUs when it was the revision's own publish (a clock second; the Arena, which marks
-- none as updates). StreamHub sets rr.hubRx on its receive thread for every game message. For an update revision,
-- arrival = the last rr.hubRx at most 100 ms before its source (none: "unmatched", e.g. a local cast or tick the match
-- client published on its own). received_to_drawn = receive-thread-to-main hop + main thread + publish to drawn.
-- Drawn to on screen adds queue_to_latch and about one vsync.
drop table if exists dw_draw;
create perfetto table dw_draw as
select c.ts, t.name = 'rr.updToDrawUs' upd, cast(c.value as int) * 1000 src_to_draw from counter c
join process_counter_track t on c.track_id = t.id where t.name in ('rr.updToDrawUs', 'rr.tickToDrawUs');

drop table if exists dw_lat;
create perfetto table dw_lat as
select d.ts, d.upd, d.src_to_draw,
  case when d.upd then d.ts - (select max(r.ts) from counter r join process_counter_track rt on r.track_id = rt.id
          where rt.name = 'rr.hubRx' and r.ts <= d.ts - d.src_to_draw and r.ts > d.ts - d.src_to_draw - 100000000) end rx_to_draw
from dw_draw d;

drop table if exists dw_pct;
create perfetto table dw_pct as
select 'src' k, src_to_draw v from dw_lat
union all select 'upd', src_to_draw from dw_lat where upd
union all select 'rx', rx_to_draw from dw_lat where rx_to_draw is not null
union all select 'hop', rx_to_draw - src_to_draw from dw_lat where rx_to_draw is not null;

select 'latency' section, (select count(*) from dw_lat) revisions,
  (select round(count(*) / max(1e-9, (max(ts) - min(ts)) / 1e9), 1) from dw_lat) per_s,
  (select sum(upd) from dw_lat) updates, (select count(rx_to_draw) from dw_lat) matched,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'src') where rn = cast(0.5 * c + 0.999 as int)) src_p50_ms,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'src') where rn = cast(0.95 * c + 0.999 as int)) src_p95_ms,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'upd') where rn = cast(0.5 * c + 0.999 as int)) upd_p50_ms,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'upd') where rn = cast(0.95 * c + 0.999 as int)) upd_p95_ms,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'rx') where rn = cast(0.5 * c + 0.999 as int)) rx_p50_ms,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'rx') where rn = cast(0.95 * c + 0.999 as int)) rx_p95_ms,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'hop') where rn = cast(0.5 * c + 0.999 as int)) hop_p50_ms,
  (select round(v / 1e6, 2) from (select v, row_number() over (order by v) rn, count(*) over () c from dw_pct where k = 'hop') where rn = cast(0.95 * c + 0.999 as int)) hop_p95_ms;
