-- frames.sql: per-frame cost of Rune Raid's fight screen in a Perfetto trace (Android, HWUI + Compose).
--
--   build/perf/tools/trace_processor -q tools/perf/frames.sql build/perf/<label>.pftrace
--
-- Record with tools/perf/jank.pftxt (measure.sh <label> <s> trace does it). Every section prints one table; the last
-- one ("gates") puts the trace gates G2-G7 of the fight-performance plan in one row.
-- The app is found by name, or, when the process name is missing (it often is), as the process whose main thread
-- has Compose:recompose slices. Frames are paired by vsync id: main `Choreographer#doFrame <vsync>` with RenderThread
-- `DrawFrames <vsync>`. A frame is late when its CPU latency (doFrame start to DrawFrames end, GPU tail not included)
-- is over one vsync period. The vsync period comes from the app's FrameTimeline when present, else 8.333 ms.

-- ---------------------------------------------------------------- the app's threads
drop table if exists rr_app;
create perfetto table rr_app as
with by_name as (
  select upid from process where name = 'com.ditto.runeraid.player'
  union select t.upid from thread t join process p using(upid) where t.tid = p.pid and t.name like '%ditto.runeraid%'
),
by_compose as (
  select t.upid, count(*) n from slice s join thread_track tt on s.track_id = tt.id join thread t using(utid)
  where s.name = 'Compose:recompose' group by t.upid order by n desc limit 1
)
select coalesce((select upid from by_name limit 1), (select upid from by_compose)) upid;

drop table if exists rr_thr;
create perfetto table rr_thr as
select
  (select upid from rr_app) upid,
  coalesce(
    (select t.utid from thread t join process p using(upid) where t.upid = (select upid from rr_app) and t.tid = p.pid),
    (select t.utid from slice s join thread_track tt on s.track_id = tt.id join thread t using(utid)
      where t.upid = (select upid from rr_app) and s.name = 'Compose:recompose' group by t.utid order by count(*) desc limit 1)
  ) main_utid,
  (select t.utid from thread t where t.upid = (select upid from rr_app) and t.name = 'RenderThread' limit 1) rt_utid;

select 'threads' section, r.upid, m.tid main_tid, m.name main_name, rt.tid rt_tid,
  (select pid from process where upid = r.upid) pid
from rr_thr r left join thread m on m.utid = r.main_utid left join thread rt on rt.utid = r.rt_utid;

-- ---------------------------------------------------------------- frames
drop table if exists rr_vsync;
create perfetto table rr_vsync as
-- The display's vsync period, not the app's frame spacing (an idle app's frames can be 2 vsyncs apart). In order:
-- SurfaceFlinger's VsyncPeriod counter (ns, most common value); 1e9 / the highest RenderRate (Hz, SurfaceFlinger);
-- the smallest expected-frame gap seen at least 3 times, snapped to whole Hz; 8.333 ms.
-- (With a single active display, as on the Fold5. Two lit displays would mix their counters.)
select coalesce(
  (select cast(c.value as int) from counter c join counter_track ct on c.track_id = ct.id
     where ct.name = 'VsyncPeriod' and c.value between 4e6 and 34e6 group by c.value order by count(*) desc limit 1),
  (select cast(round(1e9 / round(max(c.value))) as int) from counter c join counter_track ct on c.track_id = ct.id
     where ct.name = 'RenderRate' and c.value between 30 and 250),
  (select cast(round(1e9 / round(1e9 / (b * 1e5))) as int) from (
     select cast(round(d / 1e5) as int) b, count(*) n from (
       select ts - lag(ts) over (order by ts) d from expected_frame_timeline_slice where upid = (select upid from rr_app))
     where d between 4000000 and 34000000 group by b having n >= 3 order by b limit 1)),
  8333333) period_ns;

drop table if exists rr_frame;
create perfetto table rr_frame as
with df as (
  select cast(substr(s.name, 22) as int) vid, s.id, s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id
  where tt.utid = (select main_utid from rr_thr) and s.name glob 'Choreographer#doFrame [0-9]*' and s.depth = 0
),
dr as (
  select cast(substr(s.name, 12) as int) vid, s.id, s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id
  where tt.utid = (select rt_utid from rr_thr) and s.name glob 'DrawFrames [0-9]*'
)
select df.vid, df.id df_id, df.ts, df.dur main_wall, dr.id dr_id, dr.ts rt_ts, dr.dur rt_wall,
  dr.ts + dr.dur - df.ts lat, dr.ts + dr.dur end_ts
from df join dr using(vid);

-- Running / Runnable time of a thread inside an interval (thread_state, clipped to the interval).
drop table if exists rr_frame_cpu;
create perfetto table rr_frame_cpu as
select f.vid,
  (select coalesce(sum(min(st.ts + st.dur, f.ts + f.main_wall) - max(st.ts, f.ts)), 0) from thread_state st
    where st.utid = (select main_utid from rr_thr) and st.state = 'Running' and st.ts < f.ts + f.main_wall and st.ts + st.dur > f.ts) main_run,
  (select coalesce(sum(min(st.ts + st.dur, f.ts + f.main_wall) - max(st.ts, f.ts)), 0) from thread_state st
    where st.utid = (select main_utid from rr_thr) and st.state in ('R', 'R+') and st.ts < f.ts + f.main_wall and st.ts + st.dur > f.ts) main_runnable,
  (select coalesce(sum(min(st.ts + st.dur, f.rt_ts + f.rt_wall) - max(st.ts, f.rt_ts)), 0) from thread_state st
    where st.utid = (select rt_utid from rr_thr) and st.state = 'Running' and st.ts < f.rt_ts + f.rt_wall and st.ts + st.dur > f.rt_ts) rt_run,
  (select coalesce(sum(d.dur), 0) from descendant_slice(f.dr_id) d where d.name glob 'Drawing *') drawing,
  (select count(*) from descendant_slice(f.df_id) d where d.name = 'Compose:recompose') recomposes
from rr_frame f;

-- CPU frequency, as intervals per CPU, with each CPU's floor and top seen in the trace.
drop table if exists rr_freq;
create perfetto table rr_freq as
with c as (
  select ct.cpu, c.ts, c.value v, lead(c.ts) over (partition by ct.cpu order by c.ts) nts
  from counter c join cpu_counter_track ct on c.track_id = ct.id where ct.name = 'cpufreq'
)
select c.cpu, c.ts, coalesce(c.nts, (select max(ts + dur) from slice)) nts, c.v,
  min(c.v) over (partition by c.cpu) floor_v, max(c.v) over (partition by c.cpu) top_v
from c;

-- Band of a frequency against its CPU's range: floor, low (< 50 % of the range), mid, top (>= 95 %).
drop table if exists rr_frame_ctx;
create perfetto table rr_frame_ctx as
with m as (
  select f.vid,
    (select s.cpu from sched s where s.utid = (select main_utid from rr_thr) and s.ts <= f.ts and s.ts + s.dur > f.ts limit 1) main_cpu0,
    (select s.cpu from sched s where s.utid = (select main_utid from rr_thr) and s.ts >= f.ts order by s.ts limit 1) main_cpu1,
    (select s.cpu from sched s where s.utid = (select rt_utid from rr_thr) and s.ts <= f.rt_ts and s.ts + s.dur > f.rt_ts limit 1) rt_cpu0,
    (select s.cpu from sched s where s.utid = (select rt_utid from rr_thr) and s.ts >= f.rt_ts order by s.ts limit 1) rt_cpu1,
    f.ts - lag(f.end_ts) over (order by f.ts) idle_before
  from rr_frame f
)
select m.vid, coalesce(m.main_cpu0, m.main_cpu1) main_cpu, coalesce(m.rt_cpu0, m.rt_cpu1) rt_cpu, m.idle_before,
  (select q.v from rr_freq q join rr_frame f on f.vid = m.vid where q.cpu = coalesce(m.main_cpu0, m.main_cpu1) and f.ts >= q.ts and f.ts < q.nts) main_freq,
  (select q.floor_v from rr_freq q where q.cpu = coalesce(m.main_cpu0, m.main_cpu1) limit 1) main_floor,
  (select q.top_v from rr_freq q where q.cpu = coalesce(m.main_cpu0, m.main_cpu1) limit 1) main_top,
  (select q.v from rr_freq q join rr_frame f on f.vid = m.vid where q.cpu = coalesce(m.rt_cpu0, m.rt_cpu1) and f.rt_ts >= q.ts and f.rt_ts < q.nts) rt_freq,
  (select q.floor_v from rr_freq q where q.cpu = coalesce(m.rt_cpu0, m.rt_cpu1) limit 1) rt_floor,
  (select q.top_v from rr_freq q where q.cpu = coalesce(m.rt_cpu0, m.rt_cpu1) limit 1) rt_top
from m;

drop table if exists rr_f;
create perfetto table rr_f as
select f.*, c.main_run, c.main_runnable, c.rt_run, c.drawing, c.recomposes, x.main_cpu, x.rt_cpu, x.idle_before,
  x.main_freq, x.rt_freq,
  case when x.main_freq is null then '?'
       when x.main_freq <= x.main_floor * 1.01 then 'a floor'
       when x.main_freq < x.main_floor + 0.5 * (x.main_top - x.main_floor) then 'b low'
       when x.main_freq < x.main_floor + 0.95 * (x.main_top - x.main_floor) then 'c mid'
       else 'd top' end band,
  case when x.rt_freq is null then '?'
       when x.rt_freq <= x.rt_floor * 1.01 then 'a floor'
       when x.rt_freq < x.rt_floor + 0.5 * (x.rt_top - x.rt_floor) then 'b low'
       when x.rt_freq < x.rt_floor + 0.95 * (x.rt_top - x.rt_floor) then 'c mid'
       else 'd top' end rt_band,
  f.lat > (select period_ns from rr_vsync) late
from rr_frame f join rr_frame_cpu c using(vid) join rr_frame_ctx x using(vid);

-- p-th percentile helper pattern: row_number() over (order by v) = ceil(p * count).
select 'frames' section, count(*) drawn_frames, round((max(end_ts) - min(ts)) / 1e9, 1) span_s,
  round((select period_ns from rr_vsync) / 1e6, 2) vsync_ms,
  round(100.0 * sum(late) / count(*), 1) late_pct,
  round(avg(main_run) / 1e6, 2) main_running_ms,
  round(avg(main_wall) / 1e6, 2) main_wall_ms,
  round(avg(rt_wall) / 1e6, 2) rt_drawframes_ms,
  round(avg(drawing) / 1e6, 2) rt_drawing_ms,
  round(avg(rt_run) / 1e6, 2) rt_running_ms,
  round(avg(lat) / 1e6, 2) latency_ms
from rr_f;

select 'percentiles' section, k, round(max(case when rn = cast(0.5 * c + 0.999 as int) then v end) / 1e6, 2) p50,
  round(max(case when rn = cast(0.9 * c + 0.999 as int) then v end) / 1e6, 2) p90,
  round(max(case when rn = cast(0.99 * c + 0.999 as int) then v end) / 1e6, 2) p99
from (
  select k, v, row_number() over (partition by k order by v) rn, count(*) over (partition by k) c from (
    select 'main_running' k, main_run v from rr_f union all
    select 'rt_drawframes', rt_wall from rr_f union all
    select 'latency', lat from rr_f)
) group by k;

-- ---------------------------------------------------------------- RenderThread draw ops, saveLayers, damage
drop table if exists rr_rt;
create perfetto table rr_rt as
select s.name, s.dur from slice s join thread_track tt on s.track_id = tt.id where tt.utid = (select rt_utid from rr_thr)
  and s.ts >= (select min(ts) from rr_frame) and s.ts <= (select max(end_ts) from rr_frame);

select 'draw_ops' section, (select count(*) from rr_rt where name glob 'Drawing *') drawings,
  round(1.0 * (select count(*) from rr_rt where name glob '*Op') / max(1, (select count(*) from rr_rt where name glob 'Drawing *')), 1) ops_per_frame;

select 'draw_ops_by_kind' section, name, count(*) n,
  round(1.0 * count(*) / max(1, (select count(*) from rr_rt where name glob 'Drawing *')), 1) per_frame
from rr_rt where name glob '*Op' group by name order by n desc limit 12;

-- A saveLayer "every frame" shows up at >= 100 % of frames.
select 'savelayers' section, substr(s.name, 1, 60) name, count(*) n,
  round(1.0 * count(*) / (select count(*) from rr_frame), 2) per_frame,
  round(100.0 * count(distinct f.vid) / (select count(*) from rr_frame), 1) pct_frames_with
from slice s join thread_track tt on s.track_id = tt.id
  join rr_frame f on s.ts >= f.rt_ts and s.ts < f.rt_ts + f.rt_wall
where tt.utid = (select rt_utid from rr_thr) and s.name like '%saveLayer%'
group by s.name order by n desc limit 12;

select 'damage' section, name rect, count(*) n,
  round(100.0 * count(*) / (select count(*) from rr_rt where name glob 'Drawing *'), 1) pct
from rr_rt where name glob 'Drawing *' group by name order by n desc limit 6;

-- Full window = the largest rect seen. Reported as its own number.
drop table if exists rr_rect;
create perfetto table rr_rect as
with n as (select replace(replace(replace(name, '  ', ' '), '  ', ' '), '  ', ' ') nm from rr_rt where name glob 'Drawing *')
select nm name,
  cast(str_split(nm, ' ', 3) as int) - cast(str_split(nm, ' ', 1) as int) w,
  cast(str_split(nm, ' ', 4) as int) - cast(str_split(nm, ' ', 2) as int) h
from n;
select 'full_window' section, (select w || 'x' || h from rr_rect order by w * h desc limit 1) window,
  round(100.0 * sum(w * h = (select max(w * h) from rr_rect)) / count(*), 1) full_window_pct
from rr_rect;

-- ---------------------------------------------------------------- SurfaceFlinger FrameTimeline
select 'frametimeline' section, a.jank_type, count(*) n,
  round(100.0 * count(*) / (select count(*) from actual_frame_timeline_slice where upid = (select upid from rr_app)), 1) pct
from actual_frame_timeline_slice a where a.upid = (select upid from rr_app) group by a.jank_type order by n desc;

select 'app_deadline_missed' section, count(*) frames,
  sum(jank_type like '%App Deadline Missed%') adm,
  round(100.0 * sum(jank_type like '%App Deadline Missed%') / max(1, count(*)), 1) adm_pct,
  round(60.0 * sum(jank_type like '%App Deadline Missed%') / max(1e-9, (max(ts + dur) - min(ts)) / 1e9), 1) adm_per_min
from actual_frame_timeline_slice where upid = (select upid from rr_app);

-- ---------------------------------------------------------------- CPU and frequency, late frames against good ones
select 'band' section, band, count(*) n, round(avg(main_run) / 1e6, 2) main_running_ms, round(avg(rt_wall) / 1e6, 2) rt_ms,
  round(avg(lat) / 1e6, 2) lat_ms, round(100.0 * sum(late) / count(*), 1) late_pct
from rr_f group by band order by band;

-- Which CPUs and clock bands the two threads ran on at frame start, late frames against good ones (% of that class).
select 'placement' section, cls, thr, cpu, band, n, round(100.0 * n / sum(n) over (partition by cls, thr), 1) pct from (
  select case when late then 'late' else 'ok' end cls, 'main' thr, main_cpu cpu, band, count(*) n from rr_f group by 1, 2, 3, 4
  union all
  select case when late then 'late' else 'ok' end, 'rt', rt_cpu, rt_band, count(*) from rr_f group by 1, 2, 3, 4)
where n * 50 >= (select count(*) from rr_f)
order by cls, thr, n desc;

select 'cpu_range' section, cpu, cast(min(floor_v) / 1000 as int) floor_mhz, cast(max(top_v) / 1000 as int) top_mhz,
  round(100.0 * sum(case when v <= floor_v * 1.01 then nts - ts else 0 end) / sum(nts - ts), 1) pct_time_at_floor
from rr_freq where cpu in (select distinct main_cpu from rr_f union select distinct rt_cpu from rr_f) group by cpu;

select 'late_split' section, case when not late then 'ok' when main_wall > rt_wall then 'late_main' else 'late_rt' end cls,
  count(*) n, round(avg(main_run) / 1e6, 2) main_running_ms, round(avg(main_runnable) / 1e6, 2) main_runnable_ms,
  round(avg(rt_wall) / 1e6, 2) rt_ms, round(avg(lat) / 1e6, 2) lat_ms
from rr_f group by cls;

select 'idle_gap' section,
  case when idle_before is null then 'first' when idle_before < 4e6 then 'a <4ms' when idle_before < 12e6 then 'b 4-12ms'
       when idle_before < 30e6 then 'c 12-30ms' else 'd >30ms' end gap,
  count(*) n, round(avg(lat) / 1e6, 2) lat_ms, round(100.0 * sum(late) / count(*), 1) late_pct
from rr_f group by gap order by gap;

-- Cold frames: more than 30 ms idle before, main thread's CPU at its floor clock.
drop table if exists rr_cold;
create perfetto table rr_cold as select lat from rr_f where idle_before > 30e6 and band = 'a floor';
select 'cold' section, (select count(*) from rr_cold) n,
  round(100.0 * (select count(*) from rr_cold) / (select count(*) from rr_f), 1) pct_of_frames,
  (select round(lat / 1e6, 2) from (select lat, row_number() over (order by lat) rn, count(*) over () c from rr_cold)
    where rn = cast(0.9 * c + 0.999 as int)) p90_ms;

-- ---------------------------------------------------------------- Compose and hints
select 'compose' section, count(*) recomposes, round(sum(s.dur) / 1e6, 1) total_ms,
  round(count(*) / ((select max(end_ts) - min(ts) from rr_frame) / 1e9), 1) per_s,
  round(sum(s.dur) / 1e6 / ((select max(end_ts) - min(ts) from rr_frame) / 1e9), 2) ms_per_s
from slice s join thread_track tt on s.track_id = tt.id
where tt.utid = (select main_utid from rr_thr) and s.name = 'Compose:recompose';

-- ADPF / PerformanceHint slices on the app's threads (HWUI's own hint session shows as sendCpuLoad* / reportActual*).
select 'hints' section, substr(s.name, 1, 50) name, t.name thread, count(*) n
from slice s join thread_track tt on s.track_id = tt.id join thread t using(utid)
where t.upid = (select upid from rr_app)
  and (s.name like '%int%ession%' or s.name like '%ADPF%' or s.name like '%reportActual%' or s.name like '%PerformanceHint%'
       or s.name like 'sendCpuLoad%' or s.name like '%updateTarget%' or s.name like '%sendHint%')
group by 2, 3 order by n desc limit 10;

-- ---------------------------------------------------------------- gates (G2-G7) in one row
select 'gates' section,
  (select adm_pct from (select round(100.0 * sum(jank_type like '%App Deadline Missed%') / max(1, count(*)), 1) adm_pct
     from actual_frame_timeline_slice where upid = (select upid from rr_app))) g2_adm_pct,
  (select round(avg(main_run) / 1e6, 2) from rr_f) g3_main_running_ms,
  (select round(v / 1e6, 2) from (select main_run v, row_number() over (order by main_run) rn, count(*) over () c from rr_f)
     where rn = cast(0.99 * c + 0.999 as int)) g3_main_running_p99,
  (select round(avg(rt_wall) / 1e6, 2) from rr_f) g4_rt_ms,
  (select round(1.0 * (select count(*) from rr_rt where name glob '*Op') / max(1, (select count(*) from rr_rt where name glob 'Drawing *')), 1)) g5_ops,
  (select coalesce(max(p), 0) from (select round(100.0 * count(distinct f.vid) / (select count(*) from rr_frame), 1) p
     from slice s join thread_track tt on s.track_id = tt.id join rr_frame f on s.ts >= f.rt_ts and s.ts < f.rt_ts + f.rt_wall
     where tt.utid = (select rt_utid from rr_thr) and s.name like '%saveLayer%' group by s.name)) g6_max_savelayer_pct_frames,
  (select round(lat / 1e6, 2) from (select lat, row_number() over (order by lat) rn, count(*) over () c from rr_cold)
     where rn = cast(0.9 * c + 0.999 as int)) g7_cold_p90_ms,
  (select count(*) from rr_cold) g7_cold_n;
