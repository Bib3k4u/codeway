import type { Files } from "@/lib/api";

/**
 * Custom input for a mock interview problem without asking the learner to write Java: each parameter of their method gets its own box, the
 * learner types the value the way the problem shows it (`2, 7, 11, 15` or `[[1, 2], [3, 4]]`), and this turns it into the call that runs.
 */
export interface Param { name: string; type: string }
export interface Signature { method: string; params: Param[] }

export function parseSignature(files: Files): Signature | null {
  const src = files["Solution.java"] ?? "";
  const m = /public\s+(?:static\s+)?[\w<>\[\],.? ]+?\s+(\w+)\s*\(([^)]*)\)\s*(?:throws [\w., ]+)?\{/.exec(src);
  if (!m) return null;
  const params: string[] = []; let depth = 0, cur = "";
  for (const ch of m[2]) { if (ch === "<") depth++; if (ch === ">") depth--; if (ch === "," && depth === 0) { params.push(cur); cur = ""; } else cur += ch; }
  if (cur.trim()) params.push(cur);
  const out: Param[] = [];
  for (const p of params) {
    const mm = /^(.*\S)\s+(\w+)$/.exec(p.trim().replace(/\bfinal\s+/g, "").replace(/\s+/g, " "));
    if (!mm) return null;
    out.push({ type: mm[1].replace(/\s*\.\.\.$/, "[]").replace(/\s+/g, ""), name: mm[2] });
  }
  return { method: m[1], params: out };
}

// ---- types ----
type T = { kind: "scalar"; src: string } | { kind: "array" | "list" | "set"; src: string; elem: T } | { kind: "raw"; src: string };
const SCALARS = new Set(["int", "short", "byte", "long", "double", "float", "boolean", "char", "String", "Integer", "Short", "Byte", "Long", "Double", "Float", "Boolean", "Character"]);

function analyze(src: string): T {
  if (src.endsWith("[]")) { const elem = analyze(src.slice(0, -2)); return elem.kind === "raw" ? { kind: "raw", src } : { kind: "array", src, elem }; }
  let m = /^(?:List|ArrayList|LinkedList|Collection)<(.+)>$/.exec(src);
  if (m) { const elem = analyze(m[1]); return elem.kind === "raw" ? { kind: "raw", src } : { kind: "list", src, elem }; }
  m = /^(?:Set|HashSet|TreeSet|LinkedHashSet)<(.+)>$/.exec(src);
  if (m) { const elem = analyze(m[1]); return elem.kind === "raw" ? { kind: "raw", src } : { kind: "set", src, elem }; }
  return SCALARS.has(src) ? { kind: "scalar", src } : { kind: "raw", src };
}
const depthOfType = (t: T): number => (t.kind === "array" || t.kind === "list" || t.kind === "set" ? 1 + depthOfType(t.elem) : 0);
const base = (t: T): string => (t.kind === "array" || t.kind === "list" || t.kind === "set" ? base(t.elem) : t.src);
const WORDS: Record<string, string> = {
  int: "whole numbers", short: "whole numbers", byte: "whole numbers", long: "whole numbers", Integer: "whole numbers", Short: "whole numbers", Byte: "whole numbers", Long: "whole numbers",
  double: "numbers", float: "numbers", Double: "numbers", Float: "numbers", boolean: "true/false values", Boolean: "true/false values",
  char: "characters", Character: "characters", String: "words",
};
const SAMPLES: Record<string, string[]> = {
  int: ["2", "7", "11", "15"], short: ["1", "2", "3"], byte: ["1", "2", "3"], long: ["2", "7", "11"], Integer: ["2", "7", "11", "15"], Short: ["1", "2", "3"], Byte: ["1", "2", "3"], Long: ["2", "7", "11"],
  double: ["1.5", "2.5", "4"], float: ["1.5", "2.5", "4"], Double: ["1.5", "2.5", "4"], Float: ["1.5", "2.5", "4"], boolean: ["true", "false", "true"], Boolean: ["true", "false", "true"],
  char: ["a", "b", "c"], Character: ["a", "b", "c"], String: ["apple", "banana", "cherry"],
};

export interface Field { name: string; type: string; label: string; hint: string; placeholder: string; kind: "text" | "boolean" | "expression" }

/** What to show for one parameter: its name, what kind of thing to type, and an example of it. */
export function fieldFor(p: Param): Field {
  const t = analyze(p.type);
  if (t.kind === "raw") return { ...p, label: "a Java expression", hint: `${p.type}`, placeholder: "null", kind: "expression" };
  const d = depthOfType(t), b = base(t);
  const words = WORDS[b] ?? "values", sample = SAMPLES[b] ?? ["1", "2", "3"];
  if (d === 0) {
    const one = b === "String" ? "text" : b === "char" || b === "Character" ? "one character" : b === "boolean" || b === "Boolean" ? "true or false" : words.replace(/s$/, "").replace("whole number", "a whole number").replace(/^number$/, "a number");
    return { ...p, label: one, hint: one, placeholder: b === "String" ? "hello" : sample[0], kind: b === "boolean" || b === "Boolean" ? "boolean" : "text" };
  }
  if (d === 1) return { ...p, label: `list of ${words}`, hint: "separate with commas", placeholder: sample.slice(0, 4).join(", "), kind: "text" };
  const row = (a: number) => `[${sample.slice(a, a + 2).join(", ")}]`;
  return { ...p, label: `list of lists of ${words}`, hint: "one [ ] per row", placeholder: `${row(0)}, ${row(1)}`, kind: "text" };
}

// ---- reading what was typed ----
type Node = { v: string; q: boolean } | { list: Node[] };
const isList = (n: Node): n is { list: Node[] } => "list" in n;
const depthOf = (n: Node): number => (isList(n) ? 1 + Math.max(0, ...n.list.map(depthOf)) : 0);

function items(s: string, pos: { p: number }, close: string | null): Node[] | null {
  const out: Node[] = [];
  const ws = () => { while (pos.p < s.length && /\s/.test(s[pos.p])) pos.p++; };
  for (;;) {
    ws();
    if (pos.p >= s.length) return close === null ? out : null;
    const c = s[pos.p];
    if (close && c === close) { pos.p++; return out; }
    if (c === "[" || c === "{") {
      pos.p++;
      const kids = items(s, pos, c === "[" ? "]" : "}");
      if (!kids) return null;
      out.push({ list: kids });
    } else if (c === '"' || c === "'") {
      let j = pos.p + 1, v = "";
      while (j < s.length && s[j] !== c) { if (s[j] === "\\" && j + 1 < s.length) j++; v += s[j]; j++; }
      if (j >= s.length) return null;
      pos.p = j + 1; out.push({ v, q: true });
    } else {
      let j = pos.p;
      while (j < s.length && !",]}".includes(s[j])) j++;
      const v = s.slice(pos.p, j).trim();
      if (!v) return null;
      pos.p = j; out.push({ v, q: false });
    }
    ws();
    if (pos.p < s.length && s[pos.p] === ",") { pos.p++; continue; }
    if (close && s[pos.p] === close) { pos.p++; return out; }
    return pos.p >= s.length && close === null ? out : null;
  }
}

function scalar(type: string, n: Node): string {
  if (isList(n)) throw new Error("Expected a single value here, not a list.");
  const v = n.v;
  switch (type) {
    case "int": case "Integer": if (!/^[+-]?\d+$/.test(v)) throw new Error("Whole numbers only, like 7 or -3."); return v.replace(/^\+/, "");
    case "short": case "Short": case "byte": case "Byte": if (!/^[+-]?\d+$/.test(v)) throw new Error("Whole numbers only, like 7 or -3."); return `(${type.toLowerCase()}) ${v.replace(/^\+/, "")}`;
    case "long": case "Long": if (!/^[+-]?\d+$/.test(v)) throw new Error("Whole numbers only, like 7 or -3."); return `${v.replace(/^\+/, "")}L`;
    case "double": case "Double": case "float": case "Float": {
      if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(v)) throw new Error("A number, like 2 or 1.5.");
      const f = type === "float" || type === "Float";
      return /[.eE]/.test(v) ? v + (f ? "f" : "") : v + (f ? "f" : ".0");
    }
    case "boolean": case "Boolean": if (!/^(true|false)$/i.test(v)) throw new Error("Type true or false."); return v.toLowerCase();
    case "char": case "Character": if ([...v].length !== 1) throw new Error("One character only."); return `'${v === "'" ? "\\'" : v === "\\" ? "\\\\" : v}'`;
    default: return `"${v.replace(/\\/g, "\\\\").replace(/"/g, '\\"').replace(/\n/g, "\\n")}"`;
  }
}

function emit(t: T, n: Node): string {
  if (t.kind === "scalar") return scalar(t.src, n);
  if (t.kind === "raw") throw new Error("Not supported here.");
  if (!isList(n)) throw new Error("Expected a list, like [1, 2, 3].");
  const parts = n.list.map((c) => emit(t.elem, c));
  if (t.kind === "array") return `new ${t.src.slice(0, -2)}[]{${parts.join(", ")}}`;
  const impl = t.kind === "list" ? "ArrayList" : "HashSet", e = t.elem.src;
  return parts.length ? `new ${impl}<${e}>(Arrays.<${e}>asList(${parts.join(", ")}))` : `new ${impl}<${e}>()`;
}

/** The Java expression for one typed value, or the reason it can not be read. */
export function toJava(p: Param, text: string): { expr: string } | { error: string } {
  const t = analyze(p.type);
  try {
    if (t.kind === "raw") { if (!text.trim()) throw new Error("Required."); return { expr: text.trim() }; }
    if (t.kind === "scalar") {
      const isText = t.src === "String";
      if (!isText && !text.trim()) throw new Error("Required.");
      const raw = isText && text.length > 1 && /^"[\s\S]*"$/.test(text) ? text.slice(1, -1) : isText ? text : text.trim();
      return { expr: scalar(t.src, { v: raw, q: false }) };
    }
    const pos = { p: 0 }, parsed = items(text, pos, null);
    if (!parsed) throw new Error("Check the brackets and commas.");
    const d = depthOfType(t);
    const top: Node = parsed.length === 1 && isList(parsed[0]) && (parsed[0].list.length === 0 || depthOf(parsed[0]) === d) ? parsed[0] : { list: parsed };
    return { expr: emit(t, top) };
  } catch (e) { return { error: e instanceof Error ? e.message : "Could not read that." }; }
}

export interface Built { call: string | null; errors: Record<string, string> }

/** The whole call, or what is wrong with which box. Boxes still empty count as missing (no error text until something is typed). */
export function buildCall(sig: Signature, values: Record<string, string>): Built {
  const errors: Record<string, string> = {}, args: string[] = [];
  for (const p of sig.params) {
    const r = toJava(p, values[p.name] ?? "");
    if ("error" in r) errors[p.name] = r.error; else args.push(r.expr);
  }
  return { call: Object.keys(errors).length ? null : `new Solution().${sig.method}(${args.join(", ")})`, errors };
}

/** Fills the boxes from an example such as `nums = [2,7,11,15], target = 9`, when it can be matched to the parameters. */
export function prefill(sig: Signature, example: string | undefined): Record<string, string> {
  const values: Record<string, string> = {};
  for (const p of sig.params) if (analyze(p.type).src === "boolean") values[p.name] = "false";
  if (!example) return values;
  const pieces: string[] = []; let depth = 0, quote = "", cur = "";
  for (const ch of example) {
    if (quote) { if (ch === quote) quote = ""; cur += ch; continue; }
    if (ch === '"' || ch === "'") { quote = ch; cur += ch; continue; }
    if ("[{(".includes(ch)) depth++;
    if ("]})".includes(ch)) depth--;
    if (ch === "," && depth === 0) { pieces.push(cur); cur = ""; } else cur += ch;
  }
  if (cur.trim()) pieces.push(cur);
  const named: Record<string, string> = {};
  for (const piece of pieces) { const m = /^\s*(\w+)\s*[=:]\s*([\s\S]*?)\s*$/.exec(piece); if (m) named[m[1]] = m[2]; }
  if (sig.params.every((p) => p.name in named)) { for (const p of sig.params) values[p.name] = named[p.name]; }
  else if (sig.params.length === 1) values[sig.params[0].name] = example.replace(new RegExp(`^\\s*${sig.params[0].name}\\s*[=:]\\s*`), "").trim();
  return values;
}
