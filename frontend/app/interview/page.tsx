"use client";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import {
  ArrowLeftRight, ArrowRight, ChevronDown, ChevronLeft, ChevronRight, CircleDashed, Clock, GitBranch, Grid3x3, Hash, Layers, Link2, Loader2, MoveHorizontal, PlayCircle, Repeat,
  Ruler, Search, Shuffle, Target, Triangle, Waypoints, Zap, type LucideIcon,
} from "lucide-react";
import AppShell from "@/components/AppShell";
import { ApiError } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { ivApi, type Catalog, type HistoryPage, type HistoryRow, type Progress, type TopicRow } from "@/lib/interview";

const ICONS: Record<string, LucideIcon> = {
  mixed: Shuffle, "arrays-hashing": Hash, "two-pointers": ArrowLeftRight, "sliding-window": MoveHorizontal, stack: Layers, "binary-search": Search,
  "linked-list": Link2, trees: GitBranch, heap: Triangle, "recursion-backtracking": Repeat, graphs: Waypoints, "dynamic-programming": Grid3x3, greedy: Zap, intervals: Ruler,
};
const PRESETS = [{ minutes: 30, questions: 1 }, { minutes: 45, questions: 2 }, { minutes: 60, questions: 3 }, { minutes: 90, questions: 3 }];
const VERDICTS = ["Strong hire", "Hire", "Borderline", "Lean no hire", "No hire"];
const RANGES = [{ days: 0, label: "All time" }, { days: 7, label: "Last 7 days" }, { days: 30, label: "Last 30 days" }, { days: 90, label: "Last 90 days" }];
const FIELD = "input h-10 rounded-xl border border-sep bg-[var(--card)] text-[13.5px] transition hover:border-[var(--accent-fill)]";
const stagger = (i: number): React.CSSProperties => ({ animationDelay: `${Math.min(i, 14) * 35}ms` });

/** Mock interview: one topic picker that also shows how you are doing, the length and Start on a single row, and your past interviews below. */
export default function InterviewSetup() {
  const { user } = useAuth();
  const router = useRouter();
  const [catalog, setCatalog] = useState<Catalog | null>(null);
  const [progress, setProgress] = useState<Progress | null>(null);
  const [topic, setTopic] = useState("mixed");
  const [minutes, setMinutes] = useState(45);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!user) return;
    ivApi.catalog().then(setCatalog).catch((e) => setError(e instanceof ApiError ? e.message : "Could not load the interview options."));
    ivApi.progress().then(setProgress).catch(() => {});
  }, [user]);

  const left = catalog ? catalog.today.limit - catalog.today.used : 0;
  const questions = PRESETS.find((p) => p.minutes === minutes)?.questions ?? 1;
  const label = topic === "mixed" ? "Mixed topics" : catalog?.topics.find((t) => t.id === topic)?.label ?? "";
  const blocked = !catalog || left <= 0 || !!catalog.activeInterviewId;
  const byId = new Map((progress?.topics ?? []).map((t) => [t.id, t]));
  const weakest = progress?.weakest ?? null;

  const start = async () => {
    setBusy(true); setError(null);
    try {
      const s = await ivApi.start(topic === "mixed" ? "mixed" : "topic", topic === "mixed" ? null : topic, minutes);
      router.push(`/interview/${s.id}`);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Could not start the interview. Try again.");
      setBusy(false);
    }
  };

  return (
    <AppShell crumb="Mock interview" icon={Target} wide>
      <div className="space-y-6">
        <header className="rise flex flex-wrap items-end justify-between gap-3">
          <div>
            <h1 className="text-[28px] font-semibold leading-tight tracking-tight">Mock interview</h1>
            <p className="mt-1 max-w-xl text-[14.5px] text-label2">A timed Java interview with an AI interviewer. Speak or type, run your code, and get a scored report.</p>
          </div>
          {catalog && (
            <span className={`chip !h-8 !px-3 ${left > 0 ? "chip-accent" : ""}`}>
              <Clock size={14} />{left > 0 ? `${left} of ${catalog.today.limit} interviews left today` : "Today's interviews used. Back at midnight UTC"}
            </span>
          )}
        </header>

        {catalog?.activeInterviewId && (
          <div className="rise card flex items-center justify-between gap-4 !rounded-2xl px-4 py-3">
            <div className="flex items-center gap-3"><span className="grid h-8 w-8 place-items-center rounded-full bg-[var(--accent-soft)] text-accent"><PlayCircle size={17} /></span>
              <div><div className="text-[14.5px] font-medium">Interview in progress</div><div className="text-[12.5px] text-label3">The clock keeps running while you are away.</div></div></div>
            <Link href={`/interview/${catalog.activeInterviewId}`} className="btn btn-primary btn-sm">Resume<ArrowRight size={14} /></Link>
          </div>
        )}

        <section className="rise card !rounded-2xl p-4 sm:p-5" style={stagger(1)}>
          <div className="mb-3 flex items-center justify-between gap-3">
            <h2 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-label3">Choose a topic</h2>
            {weakest && (
              <button className="inline-flex items-center gap-1 text-[12.5px] font-medium text-accent hover:underline" onClick={() => { setTopic(weakest.id); setMinutes(30); }}>
                Practise {weakest.label}<ArrowRight size={12} />
              </button>
            )}
          </div>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3 lg:grid-cols-5">
            {!catalog ? Array.from({ length: 10 }, (_, i) => <div key={i} className="skeleton h-[58px] !rounded-xl" />) : catalog.topics.map((t, i) => (
              <TopicCard key={t.id} id={t.id} label={t.label} stats={byId.get(t.id)} i={i} weakest={weakest?.id === t.id} selected={topic === t.id} onPick={() => setTopic(t.id)} />
            ))}
          </div>

          <div className="mt-4 flex flex-wrap items-center gap-3 border-t border-sep pt-4">
            <div className="flex gap-1.5" role="group" aria-label="Length">
              {PRESETS.map((p) => (
                <button key={p.minutes} onClick={() => setMinutes(p.minutes)} aria-pressed={minutes === p.minutes} title={`${p.questions} ${p.questions === 1 ? "question" : "questions"}`}
                  className={`h-9 rounded-lg border px-3 text-[13.5px] font-medium tabular-nums transition active:scale-[0.97] ${minutes === p.minutes
                    ? "border-transparent bg-[var(--accent-fill)] text-[var(--accent-ink)] shadow-sm" : "border-sep bg-[var(--card-2)] hover:border-[var(--accent-fill)]"}`}>
                  {p.minutes} min
                </button>
              ))}
            </div>
            <span className="min-w-0 flex-1 text-[13px] text-label3">{label} · {questions} {questions === 1 ? "question" : "questions"} · Java</span>
            {error && <span className="text-[13px] text-bad" role="alert">{error}</span>}
            <button className="btn btn-primary !h-10" onClick={start} disabled={busy || blocked}>
              {busy ? <><Loader2 size={16} className="animate-spin" />Starting…</> : <>Start interview<ArrowRight size={16} /></>}
            </button>
          </div>
        </section>

        <History topics={catalog?.topics ?? []} enabled={!!user} />
      </div>
    </AppShell>
  );
}

/** A topic to pick: its icon, name, and how you are doing in it (a score and a bar, or a dashed icon if you have not tried it). */
function TopicCard({ id, label, stats, i, weakest, selected, onPick }: { id: string; label: string; stats?: TopicRow; i: number; weakest: boolean; selected: boolean; onPick: () => void }) {
  const Icon = ICONS[id] ?? Target;
  const mixed = id === "mixed";
  const score = stats?.score ?? null;     // the API leaves a missing score out entirely, so it can be undefined as well as null
  const [shown, setShown] = useState(0);
  useEffect(() => { const t = setTimeout(() => setShown(score ?? 0), 150 + i * 40); return () => clearTimeout(t); }, [score, i]);
  const low = score !== null && score < 40;
  return (
    <button onClick={onPick} aria-pressed={selected} style={stagger(i)}
      title={mixed ? "A different pattern for each question" : score === null ? "Not tried yet" : `${stats?.samples} ${stats?.samples === 1 ? "question" : "questions"}, ${stats?.confidence} confidence`}
      className={`rise relative flex h-[58px] items-center gap-2.5 overflow-hidden rounded-xl border bg-[var(--card-2)] px-2.5 text-left transition duration-200 hover:-translate-y-0.5 hover:shadow-md active:scale-[0.98] ${selected
        ? "border-[var(--accent-fill)] ring-1 ring-[var(--accent-fill)]" : "border-sep"}`}>
      <span className={`grid h-8 w-8 shrink-0 place-items-center rounded-lg ${selected ? "bg-[var(--accent-fill)] text-[var(--accent-ink)]" : "bg-[var(--accent-soft)] text-accent"}`}><Icon size={15} /></span>
      <span className="min-w-0 flex-1">
        <span className="block truncate text-[13px] font-medium leading-tight">{label}</span>
        <span className="block truncate text-[11px] text-label3">{mixed ? "All patterns" : score === null ? "Not tried" : `${stats?.samples} ${stats?.samples === 1 ? "question" : "questions"}`}</span>
      </span>
      {!mixed && (score === null
        ? <CircleDashed size={17} className="shrink-0 text-label3" aria-label="Not tried" />
        : <span className={`shrink-0 text-[17px] font-semibold tabular-nums ${low ? "text-bad" : ""}`}>{Math.round(score)}</span>)}
      {!mixed && score !== null && (
        <span className="absolute inset-x-0 bottom-0 h-[3px] bg-[var(--fill)]" aria-hidden>
          <span className="block h-full" style={{ width: `${Math.max(0, Math.min(100, shown))}%`, background: low ? "var(--red)" : "var(--accent-fill)", transition: "width 0.9s cubic-bezier(0.22, 1, 0.36, 1)" }} />
        </span>
      )}
      {weakest && <span className="absolute right-1 top-1 rounded-full bg-[var(--accent-fill)] px-1.5 text-[9.5px] font-semibold leading-4 text-[var(--accent-ink)]">Focus</span>}
    </button>
  );
}

/** Past interviews: search, filters, and 12 to a page. The server does the filtering, so it stays quick however many there are. */
function History({ topics, enabled }: { topics: { id: string; label: string }[]; enabled: boolean }) {
  const [q, setQ] = useState("");
  const [debounced, setDebounced] = useState("");
  const [topic, setTopic] = useState("");
  const [verdict, setVerdict] = useState("");
  const [days, setDays] = useState(0);
  const [page, setPage] = useState(0);
  const [data, setData] = useState<HistoryPage | null>(null);
  const [everHad, setEverHad] = useState(false);
  const [failed, setFailed] = useState(false);

  useEffect(() => { const t = setTimeout(() => { setDebounced(q.trim()); setPage(0); }, 300); return () => clearTimeout(t); }, [q]);
  useEffect(() => {
    if (!enabled) return;
    let current = true;
    ivApi.history({ page, q: debounced, topic, verdict, days }).then((d) => {
      if (!current) return;
      setData(d); setFailed(false);
      if (d.total > 0) setEverHad(true);
    }).catch(() => { if (current) setFailed(true); });
    return () => { current = false; };
  }, [enabled, page, debounced, topic, verdict, days]);

  const filtering = !!(debounced || topic || verdict || days);
  if (failed && !data) return null;
  if (data && data.total === 0 && !filtering && !everHad) return null;      // nothing to show until the first interview is finished

  const clear = () => { setQ(""); setTopic(""); setVerdict(""); setDays(0); setPage(0); };
  return (
    <section className="rise space-y-3" style={stagger(4)}>
      <div className="flex items-center justify-between gap-3">
        <h2 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-label3">Past interviews{data ? ` · ${data.total}` : ""}</h2>
        {filtering && <button className="text-[12.5px] text-accent hover:underline" onClick={clear}>Clear filters</button>}
      </div>
      {/* one row: the search takes the space that is left, the three filters keep a fixed width */}
      <div className="grid grid-cols-2 gap-2 lg:grid-cols-[minmax(0,1fr)_180px_150px_150px]">
        <label className="relative col-span-2 lg:col-span-1">
          <Search size={15} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-label3" />
          <input className={`${FIELD} w-full pl-9 pr-3`} placeholder="Search by topic or result" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search past interviews" />
        </label>
        <Filter label="Filter by topic" value={topic} onChange={(v) => { setTopic(v); setPage(0); }} options={[["", "All topics"], ...topics.map((t): [string, string] => [t.id, t.label])]} />
        <Filter label="Filter by result" value={verdict} onChange={(v) => { setVerdict(v); setPage(0); }} options={[["", "Any result"], ...VERDICTS.map((v): [string, string] => [v, v])]} />
        <Filter label="Filter by date" value={String(days)} onChange={(v) => { setDays(Number(v)); setPage(0); }} options={RANGES.map((r): [string, string] => [String(r.days), r.label])} />
      </div>

      {!data ? (
        <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-4">{Array.from({ length: 4 }, (_, i) => <div key={i} className="skeleton h-[58px] !rounded-xl" />)}</div>
      ) : data.items.length === 0 ? (
        <div className="card !rounded-2xl p-6 text-center text-[13.5px] text-label3">No interviews match. <button className="text-accent hover:underline" onClick={clear}>Clear filters</button></div>
      ) : (
        <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-4">{data.items.map((h, i) => <HistoryItem key={h.id} h={h} i={i} />)}</div>
      )}

      {data && data.pages > 1 && (
        <div className="flex items-center justify-center gap-3 pt-1 text-[13px] text-label2">
          <button className="btn btn-secondary btn-sm" onClick={() => setPage((p) => Math.max(0, p - 1))} disabled={page === 0} aria-label="Previous page"><ChevronLeft size={15} />Prev</button>
          <span className="tabular-nums">Page {page + 1} of {data.pages}</span>
          <button className="btn btn-secondary btn-sm" onClick={() => setPage((p) => Math.min(data.pages - 1, p + 1))} disabled={page >= data.pages - 1} aria-label="Next page">Next<ChevronRight size={15} /></button>
        </div>
      )}
    </section>
  );
}

/** A dropdown that looks like the search box next to it. */
function Filter({ label, value, onChange, options }: { label: string; value: string; onChange: (v: string) => void; options: [string, string][] }) {
  const active = value !== "" && value !== "0";
  return (
    <label className="relative">
      <select className={`${FIELD} w-full cursor-pointer appearance-none truncate pl-3 pr-8 ${active ? "!border-[var(--accent-fill)] font-medium" : "text-label2"}`}
        value={value} onChange={(e) => onChange(e.target.value)} aria-label={label}>
        {options.map(([v, text]) => <option key={v} value={v}>{text}</option>)}
      </select>
      <ChevronDown size={15} className="pointer-events-none absolute right-2.5 top-1/2 -translate-y-1/2 text-label3" />
    </label>
  );
}

function HistoryItem({ h, i }: { h: HistoryRow; i: number }) {
  const overall = h.overall ?? null;      // undefined while the report is still being written
  return (
    <Link href={`/interview/${h.id}`} style={stagger(i)} className="rise card flex h-[58px] items-center justify-between gap-3 !rounded-xl px-3.5 transition hover:-translate-y-0.5 hover:shadow-md">
      <span className="min-w-0">
        <span className="block truncate text-[13.5px] font-medium">{h.topicLabel}</span>
        <span className="block truncate text-[12px] text-label3">{new Date(h.at).toLocaleDateString(undefined, { day: "numeric", month: "short" })} · {h.durationMin} min{h.verdict ? ` · ${h.verdict}` : ""}</span>
      </span>
      <span className="shrink-0 text-[18px] font-semibold tabular-nums">{overall === null ? <Loader2 size={15} className="animate-spin text-label3" aria-label="Writing the report" /> : Math.round(overall)}</span>
    </Link>
  );
}
