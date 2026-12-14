"use client";
import { useEffect, useRef, useState } from "react";
import { CheckCircle2, ListChecks, MessageSquare, Plus, RotateCcw, Trash2 } from "lucide-react";
import { ApiError } from "@/lib/api";
import { ivApi, type IvNote } from "@/lib/interview";

const STATUS: Record<string, { label: string; cls: string }> = {
  todo: { label: "Waiting for your trace", cls: "bg-[var(--accent-soft)] text-accent" },
  answered: { label: "Answered", cls: "bg-[var(--fill)] text-label2" },
  checked: { label: "Checked", cls: "bg-[var(--green-soft)] text-ok" },
  retry: { label: "Take another look", cls: "bg-[var(--red-soft)] text-bad" },
};

/**
 * The notes pad of one problem, shared with the interviewer. The candidate writes notes and dry runs; Sam can add blocks (an example to trace),
 * and answer in a block's thread to check or correct it. Each side edits only what it wrote, so nothing is ever rewritten under the other's hands.
 */
export default function Notes({ id, notes, onNotes, askSam, askDisabled, flushRef }: {
  id: number; notes: IvNote[]; onNotes: (n: IvNote[]) => void; askSam: (text: string) => void; askDisabled: boolean;
  /** Filled with a function that saves every note still being typed, so the interviewer reads the pad as it is now. */
  flushRef: React.MutableRefObject<(() => Promise<void>) | null>;
}) {
  const writers = useRef(new Set<() => Promise<void>>());
  useEffect(() => {
    const ref = flushRef;
    ref.current = async () => { await Promise.all([...writers.current].map((f) => f())); };
    return () => { ref.current = null; };
  }, [flushRef]);
  const [error, setError] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const blocks = notes.filter((n) => n.parentId === null);
  const guard = async (job: () => Promise<IvNote[]>) => {
    setError(null);
    try { onNotes(await job()); }
    catch (e) { setError(e instanceof ApiError ? e.message : "Could not save that. Try again."); }
  };
  const add = async (kind: "note" | "dryrun") => {
    if (adding) return;
    setAdding(true);
    await guard(() => ivApi.addNote(id, kind === "dryrun" ? "Input: \n" : "", kind));
    setAdding(false);
  };

  return (
    <div className="flex h-full min-h-0 flex-col">
      <div className="flex shrink-0 flex-wrap items-center gap-1.5 border-b border-sep p-2.5">
        <button className="btn btn-secondary btn-sm" onClick={() => add("note")} disabled={adding}><Plus size={13} />Note</button>
        <button className="btn btn-secondary btn-sm" onClick={() => add("dryrun")} disabled={adding} title="Pick an input and write down what happens, step by step"><ListChecks size={13} />Dry run</button>
        <span className="mx-0.5 h-4 w-px bg-[var(--sep)]" />
        <button className="btn btn-ghost btn-sm" disabled={askDisabled} onClick={() => askSam("Could you give me an example to dry run on my notes?")}>Ask Sam for an example</button>
        <button className="btn btn-ghost btn-sm" disabled={askDisabled || blocks.length === 0} onClick={() => askSam("Could you look at my notes and tell me if they are right?")}>Ask Sam to check</button>
      </div>
      <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-3">
        {error && <div className="text-[12.5px] text-bad" role="alert">{error}</div>}
        {blocks.length === 0 && (
          <p className="px-1 py-6 text-center text-[13px] leading-relaxed text-label3">
            Think on paper here. Write your idea, or dry run your code on an example, one step at a time.
            Sam can read this, and may add an example for you to trace or point out a slip.
          </p>
        )}
        {blocks.map((b) => (
          <Block key={b.id} id={id} writers={writers} block={b} replies={notes.filter((n) => n.parentId === b.id)} onNotes={onNotes} guard={guard} />
        ))}
      </div>
    </div>
  );
}

function Block({ id, writers, block, replies, onNotes, guard }: { id: number; writers: React.MutableRefObject<Set<() => Promise<void>>>; block: IvNote; replies: IvNote[]; onNotes: (n: IvNote[]) => void; guard: (job: () => Promise<IvNote[]>) => Promise<void> }) {
  const mine = block.author === "you";
  const dry = block.kind === "dryrun";
  const [reply, setReply] = useState("");
  const [replying, setReplying] = useState(false);
  const st = dry && block.status ? STATUS[block.status] : null;
  const send = async () => {
    const t = reply.trim();
    if (!t || replying) return;
    setReplying(true);
    await guard(() => ivApi.addNote(id, t, "reply", block.id));
    setReply(""); setReplying(false);
  };
  return (
    <section className={`card overflow-hidden ${mine ? "" : "border-l-2 !border-l-[var(--accent-fill)]"}`} aria-label={`${dry ? "Dry run" : "Note"} by ${mine ? "you" : "Sam"}`}>
      <header className="flex items-center gap-2 border-b border-sep px-3 py-1.5 text-[11.5px]">
        <span className="font-semibold uppercase tracking-wide text-label3">{mine ? "You" : "Sam"} · {dry ? "dry run" : "note"}</span>
        {st && <span className={`rounded-full px-2 py-0.5 font-medium ${st.cls}`}>{st.label}</span>}
        <span className="flex-1" />
        {mine && <button className="btn btn-icon btn-ghost btn-sm" aria-label="Delete this note" title="Delete" onClick={() => guard(() => ivApi.deleteNote(id, block.id))}><Trash2 size={13} /></button>}
      </header>
      {mine
        ? <Editor id={id} writers={writers} note={block} dry={dry} onNotes={onNotes} />
        : <pre className="whitespace-pre-wrap break-words px-3 py-2.5 font-mono text-[12.5px] leading-relaxed">{block.text}</pre>}
      {replies.length > 0 && (
        <ul className="space-y-1.5 border-t border-sep bg-[var(--fill)]/40 px-3 py-2">
          {replies.map((r) => (
            <li key={r.id} className="group flex items-start gap-2 text-[12.5px]">
              <span className={`mt-0.5 shrink-0 text-[11px] font-semibold uppercase tracking-wide ${r.author === "sam" ? "text-accent" : "text-label3"}`}>{r.author === "sam" ? "Sam" : "You"}</span>
              <span className="min-w-0 flex-1 whitespace-pre-wrap break-words font-mono">{r.text}</span>
              {r.author === "you" && (
                <button className="btn btn-icon btn-ghost btn-sm opacity-0 transition-opacity group-hover:opacity-100 focus:opacity-100" aria-label="Delete this reply" onClick={() => guard(() => ivApi.deleteNote(id, r.id))}><Trash2 size={12} /></button>
              )}
            </li>
          ))}
        </ul>
      )}
      <div className="flex items-end gap-1.5 border-t border-sep p-2">
        <textarea className="input min-h-8 flex-1 resize-none rounded-md px-2 py-1.5 font-mono text-[12.5px]" rows={reply.includes("\n") || !mine && dry && block.status === "todo" ? 3 : 1} value={reply} maxLength={1500}
          aria-label={dry && !mine ? "Your trace of this dry run" : "Reply"}
          placeholder={dry && !mine ? "Write your trace here, step by step…" : "Reply or add a step…"}
          onChange={(e) => setReply(e.target.value)}
          onKeyDown={(e) => { if (e.key === "Enter" && (e.metaKey || e.ctrlKey)) { e.preventDefault(); void send(); } }} />
        <button className="btn btn-secondary btn-sm" disabled={!reply.trim() || replying} onClick={send}>{dry && !mine ? <><CheckCircle2 size={13} />Answer</> : <><MessageSquare size={13} />Reply</>}</button>
      </div>
      {dry && block.status === "retry" && <div className="flex items-center gap-1.5 px-3 pb-2 text-[11.5px] text-label3"><RotateCcw size={11} />Sam asked you to take another look. Add your corrected trace above.</div>}
    </section>
  );
}

/** The candidate's own text. It keeps what is being typed and saves a moment after the last key; a refresh from the server never overwrites unsaved typing. */
function Editor({ id, writers, note, dry, onNotes }: { id: number; writers: React.MutableRefObject<Set<() => Promise<void>>>; note: IvNote; dry: boolean; onNotes: (n: IvNote[]) => void }) {
  const [val, setVal] = useState(note.text);
  const dirty = useRef(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const latest = useRef(val);
  const [state, setState] = useState<"saved" | "saving" | "failed">("saved");

  useEffect(() => { if (!dirty.current) { setVal(note.text); latest.current = note.text; } }, [note.text]);

  const save = async () => {
    if (timer.current) { clearTimeout(timer.current); timer.current = null; }
    if (!dirty.current) return;
    const sending = latest.current;
    setState("saving");
    try {
      const list = await ivApi.editNote(id, note.id, sending);
      if (latest.current === sending) dirty.current = false;
      onNotes(list); setState("saved");
    } catch { setState("failed"); }
  };
  const saveRef = useRef(save);
  useEffect(() => { saveRef.current = save; });
  useEffect(() => {
    const set = writers.current, flush = () => saveRef.current();
    set.add(flush);
    return () => { set.delete(flush); if (dirty.current) void saveRef.current(); };   // leaving the room or the problem keeps what was typed
  }, [writers]);

  const change = (v: string) => {
    setVal(v); latest.current = v; dirty.current = true; setState("saving");
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => void save(), 800);
  };
  return (
    <div className="relative">
      <textarea className="block w-full resize-y bg-transparent px-3 py-2.5 font-mono text-[12.5px] leading-relaxed outline-none" rows={Math.min(14, Math.max(dry ? 5 : 3, val.split("\n").length + 1))}
        value={val} maxLength={4000} onChange={(e) => change(e.target.value)} onBlur={() => void save()}
        aria-label={dry ? "Your dry run" : "Your note"}
        placeholder={dry ? "Input: [2, 7, 11, 15], target 9\nstep 1: i=0, need=7, map={}\nstep 2: …" : "Write your idea, a constraint, a complexity…"} />
      <span className={`pointer-events-none absolute bottom-1 right-2 text-[10.5px] ${state === "failed" ? "text-bad" : "text-label3"}`}>{state === "saving" ? "saving…" : state === "failed" ? "not saved, retrying on the next edit" : ""}</span>
    </div>
  );
}
