"use client";
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { api, ApiError, rememberToken, type User } from "./api";
import { supabase } from "./supabase";
import { recordVisit, type LangId } from "./lang";

interface AuthCtx {
  user: User | null;
  loading: boolean;
  /** Signed in with GitHub, but Codeway's own server did not answer (as opposed to no session at all). */
  profileError: boolean;
  /** Try loading the profile again after `profileError`. */
  retryProfile: () => void;
  /** Redirects to GitHub; the user comes back to /auth/callback, then `next` (default /dashboard). */
  signInWithGitHub: (next?: string) => Promise<void>;
  signOut: () => Promise<void>;
  /** The learner picked another language: remember it (server and here) so every page follows. */
  setLanguage: (language: LangId) => void;
  /** Change what the learner is called; throws with the server's message if it's not allowed. */
  setDisplayName: (name: string) => Promise<void>;
}
const Ctx = createContext<AuthCtx | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);
  const [profileError, setProfileError] = useState(false);
  const [retryTick, setRetryTick] = useState(0);

  useEffect(() => {
    const sb = supabase();
    let alive = true;
    const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
    // Load the Codeway profile for the current Supabase session (if any). Called on start and on sign-in.
    // The server can be slow for a moment (waking its database, just restarted): a failed call is tried again a few times
    // before giving up, so a slow start is not reported as a failed sign-in.
    const load = async (token: string | null) => {
      rememberToken(token);
      if (!token) { if (alive) { setUser(null); setProfileError(false); setLoading(false); } return; }
      let failed = true;
      for (let attempt = 0; attempt < 4 && alive; attempt++) {
        try { const me = await api<User>("/auth/me"); if (alive) { setUser(me); setProfileError(false); } failed = false; break; }
        catch (e) {
          const status = e instanceof ApiError ? e.status : 0;
          // 401 is retried once (the server may still be fetching the sign-in keys); network errors and 5xx a few times
          if (status === 401 ? attempt >= 1 : status !== 0 && status < 500) break;
          await wait(status === 401 ? 4000 : 1500 * 2 ** attempt);
        }
      }
      if (alive) { if (failed) { setUser(null); setProfileError(true); } setLoading(false); }
    };
    sb.auth.getSession().then(({ data }) => load(data.session?.access_token ?? null));
    // Don't await Supabase calls inside this callback (supabase-js can deadlock); defer the profile load instead.
    const { data: sub } = sb.auth.onAuthStateChange((event, session) => {
      if (event === "SIGNED_IN") setTimeout(() => load(session?.access_token ?? null), 0);
      else if (event === "TOKEN_REFRESHED") rememberToken(session?.access_token ?? null);
      else if (event === "SIGNED_OUT") { rememberToken(null); setUser(null); }
    });
    return () => { alive = false; sub.subscription.unsubscribe(); };
  }, [retryTick]);

  const retryProfile = useCallback(() => { setLoading(true); setProfileError(false); setRetryTick((n) => n + 1); }, []);

  const signInWithGitHub = useCallback(async (next = "/dashboard") => {
    const redirectTo = `${window.location.origin}/auth/callback?next=${encodeURIComponent(next)}`;
    const { error } = await supabase().auth.signInWithOAuth({ provider: "github", options: { redirectTo } });
    if (error) throw new Error(error.message);
  }, []);

  const signOut = useCallback(async () => {
    rememberToken(null);
    setUser(null);
    await supabase().auth.signOut().catch(() => {});
  }, []);

  const setLanguage = useCallback((language: LangId) => {
    recordVisit(language);
    setUser((u) => (u && (u.preferredLanguage !== language || u.languageChosen === false) ? { ...u, preferredLanguage: language, languageChosen: true } : u));
  }, []);

  const setDisplayName = useCallback(async (name: string) => {
    const me = await api<User>("/auth/me", { displayName: name }, "PATCH");
    setUser((u) => (u ? { ...u, displayName: me.displayName } : u));
  }, []);

  const value = useMemo(() => ({ user, loading, profileError, retryProfile, signInWithGitHub, signOut, setLanguage, setDisplayName }), [user, loading, profileError, retryProfile, signInWithGitHub, signOut, setLanguage, setDisplayName]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useAuth() {
  const c = useContext(Ctx);
  if (!c) throw new Error("useAuth outside provider");
  return c;
}
