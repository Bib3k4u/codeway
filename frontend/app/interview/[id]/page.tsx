"use client";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ArrowLeft, ArrowRight, Check, CheckCircle2, ChevronDown, ChevronUp, Clock, Lightbulb, Loader2, Maximize2, Mic, MicOff, Minimize2, NotebookPen, Play, Send, Square, Target, Terminal, Volume2, VolumeX, XCircle } from "lucide-react";
import AppShell from "@/components/AppShell";
import CodeEditor from "@/components/CodeEditor";
import CoffeeLoader, { INTERVIEW_COPY } from "@/components/CoffeeLoader";
import Confetti from "@/components/Confetti";
import Markdown from "@/components/Markdown";
import Notes from "./Notes";
import Splitter from "@/components/Splitter";
import { ApiError, type Files } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { clock, ivApi, useCountdown, useSpeaker, useSpeechToText, type IvCustomResult, type IvMessage, type IvNote, type IvResult, type IvSession, type ReportQuestion, type Score } from "@/lib/interview";
import { buildCall, fieldFor, parseSignature, prefill, type Built, type Field } from "@/lib/customInput";
import { usePref } from "@/lib/prefs";
import { useStats } from "@/lib/stats";

const DIFFICULTY = ["", "Easy", "Medium", "Hard"];
const MAX_HINTS = 3;

/** The interview room. Loads the interview, keeps it fresh, and shows the right screen for its state. */
export default function Room() {
  const { id } = useParams<{ id: string }>();
  const sid = Number(id);
  const { user } = useAuth();
  const [s, setS] = useState<IvSession | null>(null);
  const [error, setError] = useState<string | null>(null);

  const reload = useCallback(async () => {
    try { setS(await ivApi.get(sid)); setError(null); }
    catch (e) { setError(e instanceof ApiError && e.status === 404 ? "This interview was not found." : e instanceof ApiError ? e.message : "Could not load the interview."); }
  }, [sid]);

  useEffect(() => { if (user) { const t = setTimeout(reload, 0); return () => clearTimeout(t); } }, [user, reload]);
  // preparing: ask again until the first problem is ready; running: refresh now and then (the interviewer's check-ins, the clock)
  const status = s?.status;
  const writing = status === "COMPLETED" && !s?.report;
  useEffect(() => {
    if (status !== "PREPARING" && status !== "ACTIVE" && !writing) return;
    const t = setInterval(reload, status === "ACTIVE" ? 30000 : 2500);
    return () => clearInterval(t);
  }, [status, writing, reload]);

  if (s?.status === "ACTIVE") return <ActiveRoom key={s.current?.index ?? 0} s={s} setS={setS} reload={reload} />;
  return (
    <AppShell fluid left={
      <span className="flex min-w-0 items-center gap-2 text-sm text-label2">
        <Link href="/interview" className="btn btn-ghost btn-sm !px-2" title="Back to mock interviews"><ArrowLeft size={15} />Mock interviews</Link>
        {s && <span className="truncate max-sm:hidden">· {s.topicLabel}</span>}
      </span>}>
      {error && !s ? <Centered><p className="text-bad">{error}</p><Link href="/interview" className="btn btn-secondary mt-4">Back to mock interviews</Link></Centered>
        : !s ? <Centered><div className="skeleton h-3 w-40" /></Centered>
        : s.status === "PREPARING" ? <Preparing />
        : s.status === "CANCELLED" ? <Centered><p className="text-[15px]">We couldn&apos;t prepare a problem just now, so this interview did not start and did not use your allowance.</p><Link href="/interview" className="btn btn-primary mt-4">Try again</Link></Centered>
        : s.status === "COMPLETED" ? <Finished s={s} />
        : null}
    </AppShell>
  );
}

function Centered({ children }: { children: React.ReactNode }) {
  return <div className="grid h-full place-items-center p-6 text-center"><div>{children}</div></div>;
}

function Preparing() {
  return (
    <div className="h-full overflow-y-auto">
      <div className="px-4 pt-4"><Link href="/interview" className="btn btn-ghost btn-sm"><ArrowLeft size={14} />Back to mock interviews</Link></div>
      <CoffeeLoader copy={INTERVIEW_COPY} />
    </div>
  );
}

function ActiveRoom({ s, setS, reload }: { s: IvSession; setS: (s: IvSession) => void; reload: () => Promise<void> }) {
  const cur = s.current!;
  const [files, setFiles] = useState<Files>(cur.files);
  const [active, setActive] = useState("Solution.java");
  const [result, setResult] = useState<IvResult | null>(cur.lastRun);
  const [busy, setBusy] = useState<"run" | "submit" | "say" | "next" | null>(null);
  const [pending, setPending] = useState<string | null>(null);
  const [text, setText] = useState("");
  const [viaVoice, setViaVoice] = useState(false);
  const [confirm, setConfirm] = useState<"next" | "end" | null>(null);
  const [tab, setTab] = useState<"problem" | "code" | "chat">("code");
  const [error, setError] = useState<string | null>(null);
  const [panel, setPanel] = useState<"cases" | "custom" | "result">("cases");
  const [panelOpen, setPanelOpen] = useState(true);
  // custom input: one box per parameter of the learner's method, filled from the first example; the call is built from them
  const signature = useMemo(() => parseSignature(files), [files]);
  const [values, setValues] = useState<Record<string, string>>(() => { const sg = parseSignature(cur.files); return sg ? prefill(sg, cur.problem.examples[0]?.input) : {}; });
  const [custom, setCustom] = useState("new Solution()");   // only when the method's signature can not be read
  const fields = useMemo(() => (signature ? signature.params.map(fieldFor) : null), [signature]);
  const built = useMemo<Built>(() => (signature ? buildCall(signature, values) : { call: custom.trim() || null, errors: {} }), [signature, values, custom]);
  const [customOut, setCustomOut] = useState<IvCustomResult | null>(null);
  const [party, setParty] = useState<"on" | "off" | null>(null);
  const [muted, setMuted] = usePref("ivMute", "0");
  const [leftTab, setLeftTab] = useState<"problem" | "notes">("problem");
  const [notes, setNotes] = useState<IvNote[]>(cur.notes ?? []);
  const flushNotes = useRef<(() => Promise<void>) | null>(null);
  const { refresh: refreshStats } = useStats();

  // layout: pane sizes persist between visits; each drag is clamped so no pane can swallow the others
  const wsRef = useRef<HTMLDivElement>(null);
  const midRef = useRef<HTMLElement>(null);
  const [descW, setDescW] = usePref("ivDescW", "340");
  const [chatW, setChatW] = usePref("ivChatW", "340");
  const [consoleH, setConsoleH] = usePref("ivConsoleH", "220");
  const descWidth = Math.min(560, Math.max(260, Number(descW) || 340));
  const chatWidth = Math.min(560, Math.max(280, Number(chatW) || 340));
  const consoleHeight = Math.min(600, Math.max(96, Number(consoleH) || 220));
  const moveDesc = (x: number) => { const r = wsRef.current?.getBoundingClientRect(); if (r) setDescW(String(Math.round(Math.min(560, r.width * 0.4, Math.max(260, x - r.left))))); };
  const moveChat = (x: number) => { const r = wsRef.current?.getBoundingClientRect(); if (r) setChatW(String(Math.round(Math.min(560, r.width * 0.4, Math.max(280, r.right - x))))); };
  const moveConsole = (y: number) => { const r = midRef.current?.getBoundingClientRect(); if (r) setConsoleH(String(Math.round(Math.min(r.height * 0.7, Math.max(96, r.bottom - y))))); };
  const [fullscreen, setFullscreen] = useState(false);
  useEffect(() => {
    const onFs = () => setFullscreen(!!document.fullscreenElement);
    document.addEventListener("fullscreenchange", onFs);
    return () => document.removeEventListener("fullscreenchange", onFs);
  }, []);
  const toggleFullscreen = () => { if (document.fullscreenElement) void document.exitFullscreen?.().catch(() => {}); else void document.documentElement.requestFullscreen?.().catch(() => {}); };

  // the interviewer may write on the pad while answering: a fresh view of the interview carries the pad; a dot shows what has not been looked at yet
  const serverNotes = cur.notes;
  const [seenServer, setSeenServer] = useState(serverNotes);
  if (serverNotes !== seenServer) { setSeenServer(serverNotes); if (serverNotes) setNotes(serverNotes); }
  const samLatest = notes.reduce((m, n) => (n.author === "sam" ? Math.max(m, n.id) : m), 0);
  const [seenSam, setSeenSam] = useState(samLatest);
  const unseen = samLatest > seenSam && leftTab !== "notes";
  if (leftTab === "notes" && seenSam < samLatest) setSeenSam(samLatest);

  const left = useCountdown(s.deadlineAt, s.serverNow);
  const speaker = useSpeaker(muted !== "1", s.id);
  const stt = useSpeechToText(useCallback((phrase: string) => { setText((t) => (t ? t + " " : "") + phrase); setViaVoice(true); }, []));

  // confetti rains for a few seconds after the first full pass, then the rest falls and it clears itself
  useEffect(() => { if (party !== "on") return; const t = setTimeout(() => setParty("off"), 3500); return () => clearTimeout(t); }, [party]);

  // time is up: the server ends the interview; ask for the final state
  const ended = useRef(false);
  useEffect(() => {
    if (left !== null && left <= 0 && !ended.current) { ended.current = true; stt.stop(); speaker.cancel(); setTimeout(reload, 1200); }
  }, [left, reload, stt, speaker]);

  // keep the code on the server while typing (a refresh or a lost connection loses nothing)
  const saved = useRef(JSON.stringify(cur.files));
  useEffect(() => {
    const now = JSON.stringify(files);
    if (now === saved.current) return;
    const t = setTimeout(() => { ivApi.saveCode(s.id, files).then(() => { saved.current = now; }).catch(() => {}); }, 2000);
    return () => clearTimeout(t);
  }, [files, s.id]);

  // The interviewer speaks each new line once. Which lines were already spoken is remembered per interview, so a refresh does not read the
  // conversation out again; the first time in the room, only the opening line of the problem is spoken.
  const spoken = useRef<number | null>(null);
  useEffect(() => {
    const msgs = s.messages.filter((m) => m.role === "interviewer");
    const key = `cw:ivSpoken:${s.id}`;
    if (spoken.current === null) {
      let saved = 0;
      try { saved = Number(localStorage.getItem(key)) || 0; } catch { /* private mode */ }
      const newest = s.messages[s.messages.length - 1];
      spoken.current = saved || (newest?.role === "interviewer" && newest.kind === "intro" ? newest.id - 1 : (msgs[msgs.length - 1]?.id ?? 0));
    }
    let said = spoken.current;
    for (const m of msgs) if (m.id > said) { speaker.speak(m.text, m.id); said = m.id; }
    if (said !== spoken.current) { spoken.current = said; try { localStorage.setItem(key, String(said)); } catch { /* ignore */ } }
  }, [s.messages, s.id, speaker]);

  // keep the chat scrolled to the latest line
  const chatEnd = useRef<HTMLDivElement>(null);
  useEffect(() => { chatEnd.current?.scrollIntoView({ block: "end" }); }, [s.messages.length, pending]);

  const sync = async () => { try { setS(await ivApi.get(s.id)); } catch { /* the next refresh will catch up */ } };
  const guard = async (kind: "run" | "submit" | "say" | "next", job: () => Promise<void>) => {
    if (busy) return;
    setBusy(kind); setError(null);
    try { await job(); }
    catch (e) {
      if (e instanceof ApiError && e.status === 409) { await reload(); return; }          // the interview ended meanwhile
      setError(e instanceof ApiError ? e.message : "Something went wrong. Try again.");
    } finally { setBusy(null); }
  };

  const run = () => guard("run", async () => { setResult(await ivApi.run(s.id, files)); setPanel("result"); setPanelOpen(true); saved.current = JSON.stringify(files); await sync(); });
  const submit = () => guard("submit", async () => {
    const r = await ivApi.submit(s.id, files);
    setResult(r); setPanel("result"); setPanelOpen(true);
    if (r.allPassed && !cur.solved) { setParty("on"); refreshStats(); }    // a solved problem counts toward the streak and the calendar
    saved.current = JSON.stringify(files); await sync(); });
  const tryCustom = () => { if (built.call) void guard("run", async () => { setCustomOut(await ivApi.custom(s.id, files, built.call!)); }); };
  const say = (said: string, spokenIt: boolean) => {
    const t = said.trim();
    if (!t || busy) return;
    stt.stop(); speaker.cancel();
    setText(""); setViaVoice(false); setPending(t);
    void guard("say", async () => { await flushNotes.current?.(); setS(await ivApi.say(s.id, t, spokenIt, files)); saved.current = JSON.stringify(files); }).finally(() => setPending(null));
  };
  const switchTo = (index: number) => guard("next", async () => { setS(await ivApi.switchTo(s.id, index, files)); });
  const next = () => guard("next", async () => { setConfirm(null); setS(await ivApi.next(s.id)); });
  const end = () => guard("next", async () => { setConfirm(null); stt.stop(); speaker.cancel(); setS(await ivApi.end(s.id)); });

  const last = s.current!.index + 1 >= s.questionCount;
  const low = left !== null && left <= 300;
  const names = Object.keys(files);

  const bar = (
    <span className="flex min-w-0 items-center gap-2 text-[13px]">
      <Link href="/interview" className="btn btn-ghost btn-sm !px-2" aria-label="Back to mock interviews" title="Leave the room (the clock keeps running; resume from Mock interview)"><ArrowLeft size={16} /></Link>
      <span className="flex items-center gap-1" role="tablist" aria-label="Problems">
        {Array.from({ length: s.questionCount }, (_, i) => {
          const row = s.questions.find((q) => q.index === i);
          const here = i === cur.index;
          return (
            <button key={i} role="tab" aria-selected={here} disabled={!row || busy !== null} onClick={() => { if (!here) void switchTo(i); }}
              title={row ? `Problem ${i + 1}: ${row.title}${row.solved ? " (solved)" : ""}` : `Problem ${i + 1}: not opened yet (use Next question)`}
              className={`btn btn-sm !min-w-8 ${here ? "btn-primary" : "btn-secondary"} ${!row ? "opacity-50" : ""}`}>
              {row?.solved ? <Check size={13} /> : null}{i + 1}
            </button>
          );
        })}
      </span>
      <span className="chip !h-7 max-xl:hidden" title={`${cur.problem.topicLabel}, ${DIFFICULTY[cur.problem.difficulty]}`}>{cur.problem.topicLabel} · {DIFFICULTY[cur.problem.difficulty]}</span>
      <span className="chip !h-7 max-md:hidden" title="Hints used (each one lowers the score)"><Lightbulb size={13} />{cur.hintsUsed}/{MAX_HINTS}</span>
    </span>
  );

  const actions = (
    <span className="flex items-center gap-1.5">
      <button className="btn btn-secondary btn-sm" onClick={run} disabled={busy !== null} title="Run the sample tests" aria-label="Run">{busy === "run" ? <Loader2 size={14} className="animate-spin" /> : <Play size={14} />}<span className="max-xl:hidden">Run</span></button>
      <button className="btn btn-primary btn-sm" onClick={submit} disabled={busy !== null} title="Check against all the tests, hidden ones included" aria-label="Submit">{busy === "submit" ? <Loader2 size={14} className="animate-spin" /> : <Check size={14} />}<span className="max-xl:hidden">Submit</span></button>
      <span className={`chip !h-7 tabular-nums ${low ? "!text-bad" : "chip-accent"}`} role="timer" aria-label="Time left"><Clock size={14} />{left === null ? "--:--" : clock(left)}</span>
      {confirm ? (
        <span className="flex items-center gap-1.5 text-[12.5px]">
          <span className="max-lg:hidden">{confirm === "end" ? "End the interview?" : last ? "Finish the interview?" : "Move to the next problem?"}</span>
          <button className="btn btn-primary btn-sm" onClick={confirm === "end" || last ? end : next} disabled={busy !== null}>Yes</button>
          <button className="btn btn-secondary btn-sm" onClick={() => setConfirm(null)}>No</button>
        </span>
      ) : (
        <>
          <button className="btn btn-secondary btn-sm" onClick={() => setConfirm("next")} disabled={busy !== null} aria-label={last ? "Finish" : "Next question"}><span className="max-xl:hidden">{last ? "Finish" : "Next question"}</span><ArrowRight size={14} /></button>
          <button className="btn btn-ghost btn-sm" onClick={() => setConfirm("end")} disabled={busy !== null}>End</button>
        </>
      )}
      <button className="btn btn-icon btn-ghost btn-sm max-lg:hidden" onClick={toggleFullscreen} aria-pressed={fullscreen} aria-label={fullscreen ? "Exit full screen" : "Full screen"} title={fullscreen ? "Exit full screen" : "Full screen"}>
        {fullscreen ? <Minimize2 size={15} /> : <Maximize2 size={15} />}
      </button>
    </span>
  );

  return (
    <AppShell fluid left={bar} actions={actions} quiet={party !== null}>
      <div className="flex h-full min-h-0 flex-col">
        <div className="flex shrink-0 gap-1 border-b border-sep p-1.5 lg:hidden" role="tablist">
          {(["problem", "code", "chat"] as const).map((t) => (
            <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)} className={`btn btn-sm flex-1 ${tab === t ? "btn-primary" : "btn-ghost"}`}>{t === "problem" ? "Problem" : t === "code" ? "Code" : "Interviewer"}</button>
          ))}
        </div>

        <div ref={wsRef} className="flex min-h-0 flex-1 bg-card max-lg:flex-col">
          {/* problem and notes */}
          <section style={{ width: descWidth, maxWidth: "40%" }} aria-label="Problem and notes"
            className={`${tab === "problem" ? "flex" : "hidden"} min-h-0 shrink-0 flex-col max-lg:!w-full max-lg:!max-w-full max-lg:flex-1 lg:flex`}>
            <div className="flex h-10 shrink-0 items-center gap-1 border-b border-sep px-2" role="tablist" aria-label="Problem or notes">
              <button role="tab" aria-selected={leftTab === "problem"} onClick={() => setLeftTab("problem")} className={`btn btn-sm ${leftTab === "problem" ? "btn-secondary" : "btn-ghost"}`}>Problem</button>
              <button role="tab" aria-selected={leftTab === "notes"} onClick={() => setLeftTab("notes")} className={`btn btn-sm ${leftTab === "notes" ? "btn-secondary" : "btn-ghost"}`} title="Think on paper and dry run your code. Sam can read and write here too.">
                <NotebookPen size={13} />Notes{notes.length > 0 && <span className="text-label3">{notes.filter((n) => n.parentId === null).length}</span>}
                {unseen && <span className="h-1.5 w-1.5 rounded-full bg-[var(--accent-fill)]" aria-label="Sam wrote something" />}
              </button>
            </div>
            <div className={`${leftTab === "problem" ? "block" : "hidden"} min-h-0 flex-1 overflow-y-auto p-4`}>
              <h2 className="text-[17px] font-semibold tracking-tight">{cur.problem.title}</h2>
              <div className="mb-3 mt-1 text-[12.5px] text-label3">{cur.problem.sampleTests} sample tests to run · {cur.problem.hiddenTests} tests when you submit</div>
              <Markdown compact>{cur.problem.statementMd}</Markdown>
              <h3 className="section-title mb-2 mt-5">Examples</h3>
              <div className="space-y-2.5">
                {cur.problem.examples.map((e, i) => (
                  <div key={i} className="card p-3 text-[13px]">
                    <div className="mb-1 text-[11.5px] font-semibold uppercase tracking-wide text-label3">Example {i + 1}</div>
                    <div><span className="text-label3">Input: </span><code className="break-words">{e.input}</code></div>
                    <div><span className="text-label3">Output: </span><code>{e.output}</code></div>
                    {e.explanation && <div className="mt-1 text-label2">{e.explanation}</div>}
                  </div>
                ))}
              </div>
            </div>
            <div className={`${leftTab === "notes" ? "block" : "hidden"} min-h-0 flex-1`}>
              <Notes id={s.id} notes={notes} onNotes={setNotes} askSam={(t) => { void say(t, false); }} askDisabled={busy !== null || !s.interviewerOnline} flushRef={flushNotes} />
            </div>
          </section>
          <div className="flex max-lg:hidden"><Splitter orientation="vertical" label="Resize the problem" onMove={moveDesc} onNudge={(d) => setDescW(String(descWidth + d))} onReset={() => setDescW("340")} /></div>

          {/* code and results */}
          <section ref={midRef} aria-label="Code" className={`${tab === "code" ? "flex" : "hidden"} min-h-0 min-w-0 flex-1 flex-col border-sep max-lg:border-t lg:flex lg:border-x`}>
            {names.length > 1 && (
              <div className="flex h-9 shrink-0 items-center gap-1 border-b border-sep px-2">
                {names.map((n) => <button key={n} className={`btn btn-sm ${active === n ? "btn-secondary" : "btn-ghost"}`} onClick={() => setActive(n)}>{n}</button>)}
              </div>
            )}
            <div className="min-h-0 flex-1">
              <CodeEditor path={active} value={files[active] ?? ""} onChange={(v) => setFiles((f) => ({ ...f, [active]: v }))}
                diagnostics={result?.diagnostics ?? []} files={files} readOnly={active !== "Solution.java"} />
            </div>
            {panelOpen && <Splitter orientation="horizontal" label="Resize the console" onMove={moveConsole} onNudge={(d) => setConsoleH(String(consoleHeight - d))} onReset={() => setConsoleH("220")} />}
            <Console open={panelOpen} height={consoleHeight} onToggle={() => setPanelOpen((o) => !o)} tab={panel} onTab={setPanel} examples={cur.problem.examples} result={result} error={error}
              fields={fields} values={values} onValues={setValues} built={built} custom={custom} onCustom={setCustom} customOut={customOut} onTry={tryCustom} busy={busy === "run" || busy === "submit"} />
          </section>
          <div className="flex max-lg:hidden"><Splitter orientation="vertical" label="Resize the interviewer" onMove={moveChat} onNudge={(d) => setChatW(String(chatWidth - d))} onReset={() => setChatW("340")} /></div>

          {/* interviewer */}
          <section style={{ width: chatWidth, maxWidth: "40%" }} aria-label="Interviewer" className={`${tab === "chat" ? "flex" : "hidden"} min-h-0 shrink-0 flex-col max-lg:!w-full max-lg:!max-w-full max-lg:flex-1 lg:flex`}>
            <div className="flex h-10 shrink-0 items-center justify-between border-b border-sep px-3">
              <div className="flex items-center gap-2 text-[13.5px] font-medium">
                <span className={`grid h-6 w-6 place-items-center rounded-full bg-[var(--accent-soft)] text-accent ${speaker.speaking ? "ring-2 ring-[var(--accent-fill)]" : ""}`}><Target size={13} /></span>Sam, interviewer
              </div>
              {speaker.blocked && muted !== "1" && (
                <button className="btn btn-primary btn-sm" onClick={() => { const last = [...s.messages].reverse().find((m) => m.role === "interviewer"); speaker.speakFromClick(last?.text ?? "Hello", last?.id); }}
                  title="Your browser waits for a click before it lets a page speak">Hear Sam</button>
              )}
              <button className="btn btn-icon btn-ghost btn-sm" onClick={() => { setMuted(muted === "1" ? "0" : "1"); }} aria-pressed={muted === "1"}
                aria-label={muted === "1" ? "Unmute the interviewer" : "Mute the interviewer"} title={muted === "1" ? "Interviewer is muted" : "Interviewer speaks aloud"}>
                {muted === "1" ? <VolumeX size={16} /> : <Volume2 size={16} />}
              </button>
            </div>
            <div className="min-h-0 flex-1 space-y-2.5 overflow-y-auto p-3" aria-live="polite">
              {!s.interviewerOnline && <div className="card p-3 text-[12.5px] text-label2">The AI interviewer is not available right now. You can still write and run code.</div>}
              {s.messages.map((m) => <Bubble key={m.id} m={m} onSpeak={speaker.supported ? () => speaker.speakFromClick(m.text, m.id) : undefined} />)}
              {pending && <Bubble m={{ id: -1, role: "candidate", kind: "chat", text: pending, spoken: viaVoice, at: 0 }} />}
              {busy === "say" && <div className="flex items-center gap-2 text-[12.5px] text-label3"><Loader2 size={13} className="animate-spin" />Sam is thinking…</div>}
              <div ref={chatEnd} />
            </div>
            <div className="shrink-0 border-t border-sep p-2.5">
              {stt.error && <div className="mb-1.5 text-[12px] text-bad">{stt.error}</div>}
              {stt.listening && stt.interim && <div className="mb-1.5 text-[12.5px] italic text-label3">{stt.interim}</div>}
              <textarea className="input w-full resize-none rounded-lg p-2.5 text-[13.5px]" rows={3} value={text} disabled={busy === "say"}
                placeholder={stt.listening ? "Listening… your words appear here, edit them before sending" : "Ask a question, explain your approach, or answer…"}
                onChange={(e) => setText(e.target.value)}
                onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); say(text, viaVoice); } }} />
              <div className="mt-1.5 flex items-center justify-between gap-2">
                <div className="flex items-center gap-1.5">
                  {stt.supported ? (
                    <button className={`btn btn-sm ${stt.listening ? "btn-primary" : "btn-secondary"}`} onClick={stt.listening ? stt.stop : stt.start} aria-pressed={stt.listening}>
                      {stt.listening ? <><Square size={13} />Stop</> : <><Mic size={14} />Speak</>}
                    </button>
                  ) : <span className="flex items-center gap-1 text-[12px] text-label3" title="This browser has no speech recognition"><MicOff size={13} />Voice not supported here</span>}
                  <button className="btn btn-ghost btn-sm" onClick={() => say("I'm stuck. Could I have a hint?", false)} disabled={busy !== null || cur.hintsUsed >= MAX_HINTS}
                    title="Hints lower your score">{<Lightbulb size={14} />}Hint</button>
                </div>
                <button className="btn btn-primary btn-sm" onClick={() => say(text, viaVoice)} disabled={busy !== null || !text.trim()}><Send size={14} />Send</button>
              </div>
            </div>

          </section>
        </div>
        {party && <Confetti running={party === "on"} onDone={() => setParty(null)} />}
      </div>
    </AppShell>
  );
}

function Bubble({ m, onSpeak }: { m: IvMessage; onSpeak?: () => void }) {
  if (m.role === "event") return <div className="text-center text-[11.5px] text-label3">{m.text}</div>;
  const mine = m.role === "candidate";
  return (
    <div className={`flex ${mine ? "justify-end" : "justify-start"}`}>
      <div className={`max-w-[88%] whitespace-pre-wrap rounded-2xl px-3 py-2 text-[13.5px] leading-snug ${mine ? "bg-[var(--accent-soft)]" : "card"}`}>
        {m.kind === "hint" && <div className="mb-0.5 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-accent"><Lightbulb size={11} />Hint</div>}
        {m.text}
        {m.spoken && <Mic size={10} className="ml-1.5 inline text-label3" aria-label="said aloud" />}
        {!mine && onSpeak && <button className="ml-1.5 inline-grid translate-y-0.5 place-items-center text-label3 hover:text-label" onClick={onSpeak} aria-label="Hear this again" title="Hear this again"><Volume2 size={13} /></button>}
      </div>
    </div>
  );
}

/** The panel under the editor: the public test cases, a place to try your own call, and what the last run or submit said. */
function Console({ open, height, onToggle, tab, onTab, examples, result, error, fields, values, onValues, built, custom, onCustom, customOut, onTry, busy }: {
  open: boolean; height: number; onToggle: () => void; tab: "cases" | "custom" | "result"; onTab: (t: "cases" | "custom" | "result") => void;
  examples: IvProblemExamples; result: IvResult | null; error: string | null; fields: Field[] | null; values: Record<string, string>; onValues: (v: Record<string, string>) => void; built: Built; custom: string; onCustom: (v: string) => void;
  customOut: IvCustomResult | null; onTry: () => void; busy: boolean;
}) {
  const tabs: ["cases" | "custom" | "result", string][] = [["cases", "Test cases"], ["custom", "Custom input"], ["result", "Result"]];
  return (
    <div className={`flex shrink-0 flex-col ${open ? "" : "border-t border-sep"}`} style={open ? { height } : undefined}>
      <div className="flex h-9 shrink-0 items-center justify-between gap-2 px-2">
        <div className="flex items-center gap-1" role="tablist">
          <Terminal size={14} className="mx-1.5 text-label3" />
          {tabs.map(([id, label]) => (
            <button key={id} role="tab" aria-selected={tab === id} onClick={() => { onTab(id); if (!open) onToggle(); }} className={`btn btn-sm ${tab === id && open ? "btn-secondary" : "btn-ghost"}`}>
              {label}{id === "result" && result && <span className={`ml-1.5 inline-block h-1.5 w-1.5 rounded-full ${result.allPassed || (result.compiled && result.total > 0 && result.passed === result.total) ? "bg-[var(--accent-fill)]" : "bg-[var(--red)]"}`} />}
            </button>
          ))}
        </div>
        <button className="btn btn-icon btn-ghost btn-sm" onClick={onToggle} aria-label={open ? "Hide the panel" : "Show the panel"}>{open ? <ChevronDown size={15} /> : <ChevronUp size={15} />}</button>
      </div>
      {open && (
        <div className="min-h-0 flex-1 overflow-y-auto border-t border-sep p-3 text-[13px]">
          {tab === "cases" && (
            <div className="space-y-2">
              <div className="text-[12px] text-label3">These are the public tests Run checks. Submit also checks hidden ones.</div>
              {examples.map((e, i) => {
                const t = result?.tests?.find((x) => x.name === `Example ${i + 1}`);
                return (
                  <div key={i} className="rounded-lg border border-sep p-2.5">
                    <div className="mb-1 flex items-center gap-1.5 font-medium">
                      {t ? (t.passed ? <CheckCircle2 size={14} className="text-accent" /> : <XCircle size={14} className="text-bad" />) : <span className="h-3.5 w-3.5 rounded-full border border-sep" />}
                      Example {i + 1}
                    </div>
                    <div className="font-mono text-[12px]"><span className="text-label3">Input </span>{e.input}</div>
                    <div className="font-mono text-[12px]"><span className="text-label3">Expected </span>{e.output}</div>
                    {t && !t.passed && t.message && <div className="mt-1 font-mono text-[12px] text-bad">{t.message}</div>}
                  </div>
                );
              })}
            </div>
          )}
          {tab === "custom" && (
            <div className="space-y-2.5">
              <div className="text-[12px] text-label3">Try your code on your own input. Type each value the way the examples show it. This is not graded.</div>
              {fields ? (
                fields.length === 0 ? <div className="text-label2">This method takes no input.</div> : fields.map((f) => {
                  const err = built.errors[f.name], v = values[f.name] ?? "";
                  return (
                    <label key={f.name} className="block">
                      <span className="mb-1 flex items-baseline gap-2 text-[12.5px]"><span className="font-semibold">{f.name}</span><span className="text-label3">{f.label}{f.kind !== "boolean" && f.hint !== f.label ? ` · ${f.hint}` : ""}</span></span>
                      {f.kind === "boolean" ? (
                        <select className="input h-9 rounded-lg px-2.5 font-mono text-[12.5px]" value={v || "false"} onChange={(e) => onValues({ ...values, [f.name]: e.target.value })}><option>true</option><option>false</option></select>
                      ) : (
                        <input className={`input h-9 w-full rounded-lg px-2.5 font-mono text-[12.5px] ${err && v.trim() ? "!border-[var(--red)]" : ""}`} value={v} spellCheck={false} placeholder={f.placeholder} aria-invalid={!!err && !!v.trim()}
                          onChange={(e) => onValues({ ...values, [f.name]: e.target.value })}
                          onKeyDown={(e) => { if (e.key === "Enter") { e.preventDefault(); onTry(); } }} />
                      )}
                      {err && v.trim() && <span className="mt-0.5 block text-[12px] text-bad">{err}</span>}
                    </label>
                  );
                })
              ) : (
                <>
                  <div className="text-[12px] text-label3">Your method&apos;s signature could not be read, so write the call yourself, like new Solution().name(…).</div>
                  <textarea className="input w-full resize-y rounded-lg p-2.5 font-mono text-[12.5px]" rows={3} value={custom} spellCheck={false} onChange={(e) => onCustom(e.target.value)}
                    onKeyDown={(e) => { if ((e.metaKey || e.ctrlKey) && e.key === "Enter") { e.preventDefault(); onTry(); } }} aria-label="Custom input" />
                </>
              )}
              <button className="btn btn-secondary btn-sm" onClick={onTry} disabled={busy || !built.call}>{busy ? <Loader2 size={14} className="animate-spin" /> : <Play size={14} />}Run</button>
              {customOut && (
                <div className="space-y-1">
                  {!customOut.compiled && customOut.diagnostics.map((d, i) => <div key={i} className="font-mono text-[12px] text-bad">{d.file ? `${d.file}:${d.line}  ` : ""}{d.message}</div>)}
                  {customOut.timedOut && <div className="text-bad">It ran out of time.</div>}
                  {customOut.stdout && <><div className="text-[11.5px] font-semibold uppercase tracking-wide text-label3">Output</div><pre className="whitespace-pre-wrap rounded-md bg-[var(--fill)] p-2 font-mono text-[12px]">{customOut.stdout}</pre></>}
                  {customOut.stderr && customOut.compiled && <pre className="whitespace-pre-wrap rounded-md bg-[var(--fill)] p-2 font-mono text-[12px] text-bad">{customOut.stderr}</pre>}
                </div>
              )}
            </div>
          )}
          {tab === "result" && <Results result={result} error={error} />}
        </div>
      )}
    </div>
  );
}

type IvProblemExamples = { input: string; output: string; explanation?: string }[];

function Results({ result, error }: { result: IvResult | null; error: string | null }) {
  if (!result && !error) return <div className="text-[12.5px] text-label3">Run checks the sample tests. Submit checks all of them, including hidden ones.</div>;
  return (
    <div>
      {error && <div className="mb-2 text-bad" role="alert">{error}</div>}
      {result && (
        <>
          <div className="mb-1.5 flex items-center gap-1.5 font-medium">
            {result.allPassed || (result.tests && result.compiled && result.passed === result.total && result.total > 0)
              ? <CheckCircle2 size={15} className="text-accent" /> : <XCircle size={15} className="text-bad" />}
            {result.summary}
          </div>
          {!result.compiled && result.diagnostics.map((d, i) => <div key={i} className="font-mono text-[12px] text-bad">{d.file ? `${d.file}:${d.line}  ` : ""}{d.message}</div>)}
          {result.timedOut && <div className="text-bad">Your code ran out of time.</div>}
          {result.tests?.map((t) => (
            <div key={t.name} className="flex items-start gap-1.5 py-0.5">{t.passed ? <Check size={13} className="mt-0.5 shrink-0 text-accent" /> : <XCircle size={13} className="mt-0.5 shrink-0 text-bad" />}
              <span><span className="font-medium">{t.name}</span>{!t.passed && t.message && <span className="text-label2"> — {t.message}</span>}</span></div>
          ))}
          {result.failures?.map((f) => (
            <div key={f.name} className="flex items-start gap-1.5 py-0.5"><XCircle size={13} className="mt-0.5 shrink-0 text-bad" />
              <span><span className="font-medium">{f.name}</span><span className="text-label2"> — {f.reason}{f.message ? `: ${f.message}` : ""}</span></span></div>
          ))}
          {result.stdout && <pre className="mt-2 whitespace-pre-wrap rounded-md bg-[var(--fill)] p-2 font-mono text-[12px]">{result.stdout}</pre>}
          {result.stderr && result.compiled && <pre className="mt-2 whitespace-pre-wrap rounded-md bg-[var(--fill)] p-2 font-mono text-[12px] text-bad">{result.stderr}</pre>}
        </>
      )}
    </div>
  );
}

/** The interview is over: the scored report (written in the background, so this waits for it), then the answer key and the transcript. */
function Finished({ s }: { s: IvSession }) {
  const r = s.report;
  const why = s.endReason === "timeout" ? "Time ran out" : s.endReason === "ended" ? "You ended the interview" : "You finished all the questions";
  return (
    <div className="mx-auto h-full max-w-3xl space-y-6 overflow-y-auto p-6 pb-16">
      <Link href="/interview" className="btn btn-secondary btn-sm -mb-2 w-fit"><ArrowLeft size={14} />Back to mock interviews</Link>
      <div><h1 className="text-[24px] font-semibold tracking-tight">Interview report</h1><p className="text-[14px] text-label2">{why} · {s.topicLabel} · {s.durationMin} minutes</p></div>
      {!r ? (
        <div className="card flex items-center gap-3 p-5"><Loader2 className="animate-spin text-accent" size={20} /><div><div className="text-[15px] font-medium">Writing your report…</div><div className="text-[13px] text-label3">The interviewer is going over your work. This takes under a minute.</div></div></div>
      ) : (
        <>
          <div className="card flex flex-wrap items-center gap-5 p-5">
            <div className="text-center"><div className="text-[44px] font-semibold leading-none tabular-nums">{r.overall}</div><div className="text-[12px] text-label3">out of 100</div></div>
            <div className="min-w-0 flex-1"><span className="chip chip-accent">{r.verdict}</span>
              <p className="mt-2 text-[14.5px] leading-relaxed">{r.summary}</p>
              {r.estimated && <p className="mt-1 text-[12px] text-label3">Some written feedback was unavailable, so part of the scoring is estimated from your results.</p>}
              {r.asked < r.planned && <p className="mt-1 text-[12px] text-label3">{r.asked} of {r.planned} planned questions were reached.</p>}</div>
          </div>
          <div className="grid gap-3 sm:grid-cols-3">
            <ListCard title="Strengths" items={r.strengths} />
            <ListCard title="To work on" items={r.weaknesses} />
            <ListCard title="Practise next" items={r.practice} />
          </div>
          {r.questions.map((q) => <QuestionReport key={q.index} q={q} />)}
        </>
      )}
      <details className="card p-4"><summary className="cursor-pointer text-[14px] font-medium">Transcript</summary>
        <div className="mt-3 space-y-2">{s.messages.map((m) => <Bubble key={m.id} m={m} />)}</div></details>
      <div className="flex gap-2"><Link href="/interview" className="btn btn-primary">Back to mock interviews</Link></div>
    </div>
  );
}

function ListCard({ title, items }: { title: string; items: string[] }) {
  if (!items?.length) return null;
  return <div className="card p-4"><div className="section-title mb-2">{title}</div><ul className="space-y-1.5 text-[13.5px] leading-snug">{items.map((t, i) => <li key={i} className="flex gap-2"><span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--accent-fill)]" />{t}</li>)}</ul></div>;
}

const DIMENSIONS: [keyof NonNullable<ReportQuestion["breakdown"]>, string][] = [
  ["correctness", "Correctness (hidden tests)"], ["approach", "Approach and reasoning"], ["complexity", "Complexity analysis"],
  ["quality", "Code quality"], ["understanding", "Understanding the problem"], ["communication", "Communication"],
];

function QuestionReport({ q }: { q: ReportQuestion }) {
  return (
    <section className="card space-y-3 p-5">
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0"><h2 className="text-[16px] font-semibold tracking-tight">{q.index + 1}. {q.title}</h2>
          <div className="text-[12.5px] text-label3">{q.topicLabel} · {DIFFICULTY[q.difficulty]} · {q.minutes} min · {q.runs} runs · {q.submits} submits · {q.hintsUsed} hints</div></div>
        <div className="text-right"><div className="text-[26px] font-semibold leading-none tabular-nums">{q.total}</div><div className="text-[11.5px] text-label3">{q.solved ? "solved" : q.attempted ? `${q.testsPassed}/${q.testsTotal || "–"} tests` : "not attempted"}</div></div>
      </div>
      {q.breakdown && (
        <div className="space-y-1.5">
          {DIMENSIONS.map(([k, label]) => {
            const d = q.breakdown![k] as Score;
            return (
              <div key={k} className="flex items-center gap-3 text-[12.5px]">
                <span className="w-44 shrink-0 text-label2">{label}</span>
                <span className="h-1.5 min-w-0 flex-1 overflow-hidden rounded-full bg-[var(--fill)]"><span className="block h-full rounded-full bg-[var(--accent-fill)]" style={{ width: `${(d.score / d.max) * 100}%` }} /></span>
                <span className="w-12 shrink-0 text-right tabular-nums text-label3">{Math.round(d.score * 10) / 10}/{d.max}</span>
              </div>
            );
          })}
          {(q.breakdown.hints !== 0 || q.breakdown.time !== 0) && <div className="text-[12px] text-label3">Adjustments: {q.breakdown.hints !== 0 && `hints ${q.breakdown.hints}`}{q.breakdown.hints !== 0 && q.breakdown.time !== 0 && ", "}{q.breakdown.time !== 0 && `time ${q.breakdown.time}`}</div>}
        </div>
      )}
      <p className="text-[14px] leading-relaxed">{q.feedback}</p>
      {q.complexityClaimed && <p className="text-[13px] text-label2">You said: <span className="font-medium">{q.complexityClaimed}</span>{q.complexityCorrect === true ? " (correct)" : q.complexityCorrect === false ? " (not quite)" : ""}</p>}
      <div className="grid gap-3 sm:grid-cols-2"><ListCard title="Did well" items={q.strengths ?? []} /><ListCard title="Improve" items={q.improvements ?? []} /></div>
      {!!q.pad?.length && (
        <details className="text-[13.5px]"><summary className="cursor-pointer font-medium">Your notes pad ({q.pad.filter((n) => n.parentId === null).length})</summary>
          <div className="mt-2 space-y-2">
            {q.pad.filter((n) => n.parentId === null).map((b) => (
              <div key={b.id} className="rounded-lg border border-sep p-2.5">
                <div className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-label3">{b.author === "sam" ? "Sam" : "You"} · {b.kind === "dryrun" ? "dry run" : "note"}{b.status ? ` · ${b.status}` : ""}</div>
                <pre className="whitespace-pre-wrap break-words font-mono text-[12.5px]">{b.text}</pre>
                {q.pad!.filter((r) => r.parentId === b.id).map((r) => (
                  <div key={r.id} className="mt-1.5 border-l-2 border-sep pl-2 text-[12.5px]"><span className="font-semibold">{r.author === "sam" ? "Sam" : "You"}: </span><span className="whitespace-pre-wrap break-words font-mono">{r.text}</span></div>
                ))}
              </div>
            ))}
          </div>
        </details>
      )}
      {q.reference && (
        <details className="text-[13.5px]"><summary className="cursor-pointer font-medium">Reference solution and notes</summary>
          <div className="mt-2 space-y-2">
            {q.reference.notes?.approach && <p><span className="font-medium">Approach: </span>{q.reference.notes.approach}</p>}
            {q.reference.notes?.optimalTime && <p><span className="font-medium">Best complexity: </span>time {q.reference.notes.optimalTime}, space {q.reference.notes.optimalSpace}{q.reference.notes.bruteForce ? `. Brute force: ${q.reference.notes.bruteForce}` : ""}</p>}
            <Markdown compact>{"```java\n" + q.reference.solution + "\n```"}</Markdown>
            {!!q.reference.notes?.followUps?.length && <div><span className="font-medium">Follow-ups to think about:</span><ul className="ml-4 list-disc">{q.reference.notes.followUps.map((f, i) => <li key={i}>{f}</li>)}</ul></div>}
          </div>
        </details>
      )}
    </section>
  );
}
