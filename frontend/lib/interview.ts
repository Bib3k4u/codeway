"use client";
import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { accessToken, api, ApiError, type Diagnostic, type Files } from "./api";

export interface Topic { id: string; label: string; covers: string }
export interface Preset { minutes: number; questions: number }
export interface Catalog { topics: Topic[]; presets: Preset[]; today: { used: number; limit: number }; activeInterviewId: number | null }

export interface IvProblem {
  title: string; topic: string; topicLabel: string; difficulty: number; expectedMinutes: number; statementMd: string;
  examples: { input: string; output: string; explanation?: string }[]; starterFiles: Files; sampleTests: number; hiddenTests: number;
}
export interface IvMessage { id: number; role: "interviewer" | "candidate" | "event"; kind: string; text: string; spoken: boolean; at: number }
export interface IvQuestionRow {
  index: number; title: string; topicLabel: string; difficulty: number; solved: boolean; hintsUsed: number; runs: number; submits: number;
  testsPassed: number; testsTotal: number; score: unknown;
}
/** What Run or Submit returned: the same shape for both, Submit adds `failures` and `allPassed`. */
export interface IvResult {
  compiled: boolean; diagnostics: Diagnostic[]; stdout: string; stderr: string; timedOut: boolean; passed: number; total: number; summary: string;
  tests?: { name: string; passed: boolean; message: string }[];
  failures?: { name: string; reason: string; message: string }[];
  allPassed?: boolean;
}
export interface IvCustomResult { compiled: boolean; diagnostics: Diagnostic[]; stdout: string; stderr: string; timedOut: boolean }
export interface IvCurrent {
  index: number; problem: IvProblem; files: Files; lastRun: IvResult | null; hintsUsed: number; runs: number; submits: number; solved: boolean;
  bestPassed: number; bestTotal: number;
}
export interface IvSession {
  id: number; status: "PREPARING" | "ACTIVE" | "COMPLETED" | "CANCELLED"; mode: string; topic: string | null; topicLabel: string; durationMin: number;
  questionCount: number; serverNow: number; deadlineAt: number | null; endedAt: number | null; endReason: string | null;
  current: IvCurrent | null; questions: IvQuestionRow[]; messages: IvMessage[]; interviewerOnline: boolean; report: Report | null; overallScore: number | null;
}

export interface TopicRow { id: string; label: string; score: number | null; samples: number; confidence: "none" | "low" | "medium" | "high"; updatedAt: number | null }
export interface HistoryRow { id: number; at: number; topic?: string | null; topicLabel: string; durationMin: number; questions: number; overall: number | null; verdict: string | null; endReason: string | null }
export interface Progress { topics: TopicRow[]; weakest?: TopicRow | null }
export interface HistoryPage { items: HistoryRow[]; page: number; size: number; total: number; pages: number }
export interface HistoryQuery { page: number; q: string; topic: string; verdict: string; days: number }

export interface Score { score: number; max: number }
export interface ReportQuestion {
  index: number; title: string; topic: string; topicLabel: string; difficulty: number; solved: boolean; testsPassed: number; testsTotal: number; hintsUsed: number;
  runs: number; submits: number; minutes: number; attempted: boolean; total: number; feedback: string; strengths?: string[]; improvements?: string[];
  estimated?: boolean; complexityClaimed?: string; complexityCorrect?: boolean | null;
  breakdown?: { correctness: Score; approach: Score; complexity: Score; quality: Score; understanding: Score; communication: Score; hints: number; time: number };
  reference?: { solution: string; notes?: { approach?: string; bruteForce?: string; optimalTime?: string; optimalSpace?: string; pitfalls?: string[]; followUps?: string[] } };
}
export interface Report {
  overall: number; verdict: string; asked: number; planned: number; endReason: string | null; estimated: boolean; summary: string;
  strengths: string[]; weaknesses: string[]; practice: string[]; questions: ReportQuestion[];
}

export const ivApi = {
  /** Sam's voice for one of his lines, made on the server (an MP3, never stored). Fails with the HTTP status: 501 means the server has no voice. */
  speech: async (id: number, messageId: number): Promise<Blob> => {
    const token = await accessToken();
    let res: Response;
    try { res = await fetch(`/api/interviews/${id}/messages/${messageId}/speech`, { method: "POST", headers: token ? { Authorization: `Bearer ${token}` } : {} }); }
    catch { throw new ApiError("Can't reach the server.", 0); }
    if (!res.ok) throw new ApiError("Voice unavailable", res.status);
    const blob = await res.blob();
    if (blob.size === 0) throw new ApiError("Voice made no sound", 204);
    return blob;
  },
  progress: () => api<Progress>("/interviews/progress"),
  history: (h: HistoryQuery) => api<HistoryPage>(`/interviews/history?page=${h.page}&size=12&days=${h.days}&q=${encodeURIComponent(h.q)}&topic=${encodeURIComponent(h.topic)}&verdict=${encodeURIComponent(h.verdict)}`),
  catalog: () => api<Catalog>("/interviews/catalog"),
  start: (mode: "mixed" | "topic", topic: string | null, minutes: number) => api<IvSession>("/interviews", { mode, topic, minutes }),
  get: (id: number) => api<IvSession>(`/interviews/${id}`),
  saveCode: (id: number, files: Files) => api<void>(`/interviews/${id}/code`, { files }, "PUT"),
  run: (id: number, files: Files) => api<IvResult>(`/interviews/${id}/run`, { files }),
  submit: (id: number, files: Files) => api<IvResult>(`/interviews/${id}/submit`, { files }),
  custom: (id: number, files: Files, code: string) => api<IvCustomResult>(`/interviews/${id}/custom`, { files, code }),
  say: (id: number, text: string, spoken: boolean, files: Files) => api<IvSession>(`/interviews/${id}/messages`, { text, spoken, files }),
  switchTo: (id: number, index: number, files: Files) => api<IvSession>(`/interviews/${id}/switch`, { index, files }),
  next: (id: number) => api<IvSession>(`/interviews/${id}/next`, {}),
  end: (id: number) => api<IvSession>(`/interviews/${id}/end`, {}),
};

/** mm:ss, or h:mm:ss from an hour up. */
export function clock(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), r = s % 60;
  const two = (n: number) => String(n).padStart(2, "0");
  return h > 0 ? `${h}:${two(m)}:${two(r)}` : `${two(m)}:${two(r)}`;
}

/**
 * Seconds left on the server's clock. The server's "now" at the time of the response is compared with this device's clock once, so a
 * wrong device clock cannot add or remove time; it only ticks locally between responses.
 */
export function useCountdown(deadlineAt: number | null, serverNow: number | undefined): number | null {
  const [left, setLeft] = useState<number | null>(null);
  useEffect(() => {
    if (deadlineAt == null || !serverNow) return;
    const offset = serverNow - Date.now();
    const calc = () => setLeft(Math.max(0, (deadlineAt - (Date.now() + offset)) / 1000));
    const first = setTimeout(calc, 0);
    const t = setInterval(calc, 500);
    return () => { clearTimeout(first); clearInterval(t); };
  }, [deadlineAt, serverNow]);
  return deadlineAt == null ? null : left;
}

// ---- voice (the browser's own speech recognition and speech synthesis: nothing is uploaded to Codeway) ----
interface RecognitionResult { isFinal: boolean; 0: { transcript: string } }
interface Recognition {
  continuous: boolean; interimResults: boolean; lang: string; onresult: ((e: { resultIndex: number; results: ArrayLike<RecognitionResult> }) => void) | null;
  onerror: ((e: { error: string }) => void) | null; onend: (() => void) | null; start(): void; stop(): void;
}
type RecognitionCtor = new () => Recognition;
const noop = () => () => {};
/** Whether this browser has a feature; false while rendering on the server so the first paint matches. */
function useBrowserHas(check: () => boolean): boolean { return useSyncExternalStore(noop, check, () => false); }
function recognitionCtor(): RecognitionCtor | null {
  if (typeof window === "undefined") return null;
  const w = window as unknown as { SpeechRecognition?: RecognitionCtor; webkitSpeechRecognition?: RecognitionCtor };
  return w.SpeechRecognition ?? w.webkitSpeechRecognition ?? null;
}

/**
 * Speech to text. `onText` gets each finished phrase (to append to an editable box); `interim` is what is being heard right now.
 * Unsupported browsers (Firefox, some others) report `supported: false` and the room falls back to typing.
 */
export function useSpeechToText(onText: (phrase: string) => void) {
  const supported = useBrowserHas(() => recognitionCtor() !== null);
  const [listening, setListening] = useState(false);
  const [interim, setInterim] = useState("");
  const [error, setError] = useState<string | null>(null);
  const rec = useRef<Recognition | null>(null);
  const wanted = useRef(false);
  const cb = useRef(onText);
  useEffect(() => { cb.current = onText; }, [onText]);

  const stop = useCallback(() => { wanted.current = false; rec.current?.stop(); setListening(false); setInterim(""); }, []);
  const start = useCallback(() => {
    const Ctor = recognitionCtor();
    if (!Ctor || wanted.current) return;
    setError(null);
    const r = new Ctor();
    r.continuous = true; r.interimResults = true; r.lang = "en-US";
    r.onresult = (e) => {
      let live = "";
      for (let i = e.resultIndex; i < e.results.length; i++) {
        const res = e.results[i];
        if (res.isFinal) cb.current(res[0].transcript.trim()); else live += res[0].transcript;
      }
      setInterim(live);
    };
    r.onerror = (e) => {
      if (e.error === "no-speech" || e.error === "aborted") return;
      setError(e.error === "not-allowed" ? "Microphone access is blocked. Allow it in the browser, or type instead." : "Voice input stopped. You can type instead.");
      wanted.current = false; setListening(false);
    };
    // the browser ends a recognition after a pause: keep listening until the learner stops it
    r.onend = () => { if (wanted.current) { try { r.start(); } catch { /* already restarting */ } } else setListening(false); };
    rec.current = r; wanted.current = true;
    try { r.start(); setListening(true); } catch { wanted.current = false; }
  }, []);
  useEffect(() => () => { wanted.current = false; rec.current?.stop(); }, []);
  return { supported, listening, interim, error, start, stop };
}

/** Splits a reply into sentences of at most about 200 characters: long utterances are cut off by some browsers' network voices. */
function sentences(text: string): string[] {
  const parts = text.match(/[^.!?\n]+[.!?]*\s*/g) ?? [text];
  const out: string[] = [];
  for (const part of parts) {
    if (out.length && out[out.length - 1].length + part.length <= 200) out[out.length - 1] += part; else out.push(part);
  }
  return out.map((x) => x.trim()).filter(Boolean);
}

const MALE_VOICE = /\b(daniel|alex|aaron|fred|tom|lee|oliver|arthur|gordon|rishi|david|mark|george|james|guy|ryan|christopher|eric|davis|brian|andrew|roger|steffan|male)\b/i;
const FEMALE_VOICE = /\b(samantha|karen|moira|susan|victoria|zira|hazel|jenny|aria|emma|libby|sonia|fiona|tessa|veena|kate|serena|female)\b/i;

/**
 * The interviewer is Sam, so a male English voice is chosen when the device has one (voice names differ per system, so they are matched by name).
 * Voices installed on the device are preferred: they start at once and need no network (Google's online voices stop working when that service is
 * unreachable). `level` is how far a failed attempt has fallen back: 0 male voice, 1 any installed English voice, 2 the browser's default.
 */
function pickVoice(synth: SpeechSynthesis, level: number): SpeechSynthesisVoice | null {
  if (level >= 2) return null;
  const english = synth.getVoices().filter((v) => /^en[-_]/i.test(v.lang));
  const rank = (v: SpeechSynthesisVoice) => (/^en[-_](us|gb)$/i.test(v.lang) ? 0 : 1);
  const best = (list: SpeechSynthesisVoice[]) => [...list].sort((a, b) => rank(a) - rank(b))[0];
  const local = english.filter((v) => v.localService);
  const male = (list: SpeechSynthesisVoice[]) => list.filter((v) => MALE_VOICE.test(v.name) && !FEMALE_VOICE.test(v.name));
  if (level === 1) return best(male(local)) ?? best(local.filter((v) => !FEMALE_VOICE.test(v.name))) ?? best(local) ?? null;
  return best(male(local)) ?? best(male(english)) ?? best(local.filter((v) => !FEMALE_VOICE.test(v.name))) ?? best(local) ?? english[0] ?? null;
}

/**
 * Chrome lists only its online voices at first and adds the ones installed on the device a few seconds later, so the first line waits briefly
 * for an installed voice. Once that has been seen (or the wait has run out) later lines do not wait again.
 */
let voicesSettled = false;
/** Until when the server voice is not tried (set when it failed; Infinity when the server has none). */
let serverVoiceDownUntil = 0;
function whenVoicesReady(synth: SpeechSynthesis, go: () => void) {
  const hasLocal = () => synth.getVoices().some((v) => v.localService);
  if (voicesSettled || hasLocal()) { voicesSettled = true; go(); return; }
  let done = false;
  const once = () => { if (done) return; done = true; voicesSettled = true; synth.removeEventListener("voiceschanged", check); go(); };
  const check = () => { if (hasLocal()) once(); };
  synth.addEventListener("voiceschanged", check);
  setTimeout(once, 2000);
}

/**
 * Text to speech for the interviewer. Speaks when `enabled`; stops at once when muted or when the page goes away. Browsers only allow speech
 * after the learner has interacted with the page (a reload loses that), so a line that could not start sets `blocked`: the room then offers a
 * button, and clicking it speaks the line. If a voice does not start (a network voice that is unreachable), the browser's default voice is tried.
 */
export function useSpeaker(enabled: boolean, interviewId?: number) {
  const supported = useBrowserHas(() => "speechSynthesis" in window);
  const [speaking, setSpeaking] = useState(false);
  const [blocked, setBlocked] = useState(false);
  // Chrome stops an utterance that nothing references any more, so the ones in flight are kept here until they end
  const live = useRef<SpeechSynthesisUtterance[]>([]);
  const alive = useRef(true);
  // Server voice: lines wait here and play one after another
  const audio = useRef<HTMLAudioElement | null>(null);
  const queue = useRef<{ messageId: number; text: string }[]>([]);
  const busy = useRef(false);
  // Bumped by every stop, so a retry that was waiting for a line that has since been cancelled does not speak it
  const gen = useRef(0);
  const stopVoice = useCallback(() => {
    gen.current++;
    if (typeof window !== "undefined" && "speechSynthesis" in window) window.speechSynthesis.cancel();
    live.current = []; queue.current = []; busy.current = false;
    if (audio.current) { audio.current.pause(); audio.current = null; }
  }, []);
  const cancel = useCallback(() => { stopVoice(); setSpeaking(false); }, [stopVoice]);
  // Leaving the page stops the voice. In development React mounts, unmounts and mounts again at once, which must not cut off a line just started:
  // the stop waits a tick and only happens if the room really is gone.
  useEffect(() => {
    alive.current = true;
    return () => { alive.current = false; setTimeout(() => { if (!alive.current) stopVoice(); }, 0); };
  }, [stopVoice]);
  useEffect(() => { if (!enabled) stopVoice(); }, [enabled, stopVoice]);

  const speakNow = useCallback(function run(text: string, level = 0) {
    if (typeof window === "undefined" || !("speechSynthesis" in window)) return;
    const synth = window.speechSynthesis;
    const clean = text.replace(/[`*_#>]/g, "").trim();
    if (!clean) return;
    let started = false;
    const mine = gen.current;
    // The chosen voice failed or never started: try the browser's default voice once, then ask for a click
    const fallback = () => { if (gen.current !== mine) return; if (level < 2) { stopVoice(); run(text, level + 1); } else setBlocked(true); };
    const finish = (u: SpeechSynthesisUtterance) => { live.current = live.current.filter((x) => x !== u); if (live.current.length === 0) setSpeaking(false); };
    if (synth.paused) synth.resume();
    // Called inside the click that asked for it, `speak` keeps the browser's permission; the wait for voices is skipped when they are already loaded.
    const begin = () => sentences(clean).forEach((part, index) => {
      const u = new SpeechSynthesisUtterance(part);
      const voice = pickVoice(synth, level);
      if (voice) { u.voice = voice; u.lang = voice.lang; } else u.lang = "en-US";
      u.rate = 1.02;
      if (index === 0) u.onstart = () => { started = true; setSpeaking(true); setBlocked(false); };
      u.onend = () => finish(u);
      u.onerror = (e) => {
        finish(u);
        if (e.error === "interrupted" || e.error === "canceled") return;
        if (e.error === "not-allowed") { setBlocked(true); return; }
        console.warn("[interview] speech failed with", voice?.name ?? "the default voice", "-", e.error);
        if (!started) fallback();
      };
      live.current.push(u);
      synth.speak(u);
    });
    whenVoicesReady(synth, () => {
      if (gen.current !== mine) return;
      begin();
      // Nothing started after a moment: try the next voice down (the chosen one may be a network voice that cannot be reached), then ask for a click.
      setTimeout(() => { if (!started) fallback(); }, 3000);
    });
  }, [stopVoice]);

  // The server's voice, when it has one. A failure falls back to the browser's voice for that line and pauses the server voice for a while
  // (for good when the server says it has none) so a broken voice does not slow every line down.
  const pump = useCallback(function run() {
    if (busy.current || interviewId === undefined) return;
    const next = queue.current.shift();
    if (!next) return;
    busy.current = true;
    const mine = gen.current;
    const fail = (status: number) => {
      if (gen.current !== mine) return;
      busy.current = false;
      serverVoiceDownUntil = Date.now() + (status === 501 ? Infinity : status === 429 ? 600_000 : 60_000);
      speakNow(next.text);
    };
    ivApi.speech(interviewId, next.messageId).then((blob) => {
      if (gen.current !== mine) return;
      const url = URL.createObjectURL(blob);
      const a = new Audio(url);
      audio.current = a;
      const release = () => URL.revokeObjectURL(url);
      a.onplaying = () => { setSpeaking(true); setBlocked(false); };
      a.onended = () => { release(); if (gen.current !== mine) return; audio.current = null; busy.current = false; if (queue.current.length) run(); else setSpeaking(false); };
      a.onerror = () => { release(); fail(0); };
      a.play().catch((e: unknown) => {
        release();
        if (gen.current !== mine) return;
        audio.current = null; busy.current = false;
        if ((e as { name?: string })?.name === "NotAllowedError") setBlocked(true); else fail(0);
      });
    }).catch((e: unknown) => fail(e instanceof ApiError ? e.status : 0));
  }, [interviewId, speakNow]);

  const say = useCallback((text: string, messageId?: number) => {
    if (messageId !== undefined && interviewId !== undefined && Date.now() >= serverVoiceDownUntil) { queue.current.push({ messageId, text }); pump(); }
    else speakNow(text);
  }, [interviewId, pump, speakNow]);

  /** Speaks a line of the interviewer; `messageId` lets the server make it in Sam's voice, else the browser's voice is used. */
  const speak = useCallback((text: string, messageId?: number) => { if (enabled) say(text, messageId); }, [enabled, say]);
  /** For a click: speaks even if the browser had blocked the automatic one. */
  const speakFromClick = useCallback((text: string, messageId?: number) => { stopVoice(); setBlocked(false); say(text, messageId); }, [stopVoice, say]);
  return { supported, speaking, blocked, speak, speakFromClick, cancel };
}

/** A call to try, built from the starter's method signature: `new Solution().name(new int[]{}, 0)`. */
export function starterCall(files: Files): string {
  const src = files["Solution.java"] ?? "";
  const m = /public\s+(?:static\s+)?[\w<>\[\],.? ]+?\s+(\w+)\s*\(([^)]*)\)\s*(?:throws [\w., ]+)?\{/.exec(src);
  if (!m) return "new Solution()";
  const sample = (type: string): string => {
    const t = type.trim().replace(/final\s+/, "").replace(/\s+/g, " ");
    if (/^(int|short|byte)$/.test(t)) return "0";
    if (t === "long") return "0L";
    if (/^(double|float)$/.test(t)) return "0.0";
    if (t === "boolean") return "false";
    if (t === "char") return "'a'";
    if (t === "String") return '""';
    if (/\[\]\[\]$/.test(t)) return `new ${t.replace(/\[\]\[\]$/, "[0][0]")}`;
    if (/\[\]$/.test(t)) return `new ${t.replace(/\[\]$/, "[0]")}`;
    if (/^List</.test(t)) return "new ArrayList<>()";
    if (/^(Map|HashMap)</.test(t)) return "new HashMap<>()";
    if (/^Set</.test(t)) return "new HashSet<>()";
    return "null";
  };
  // split the parameters on top-level commas (generic types contain commas)
  const params: string[] = []; let depth = 0, cur = "";
  for (const ch of m[2]) { if (ch === "<") depth++; if (ch === ">") depth--; if (ch === "," && depth === 0) { params.push(cur); cur = ""; } else cur += ch; }
  if (cur.trim()) params.push(cur);
  const args = params.map((p) => sample(p.trim().replace(/\s+\w+$/, "")));
  return `new Solution().${m[1]}(${args.join(", ")})`;
}
