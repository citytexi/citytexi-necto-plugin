import { useEffect, useState } from "preact/hooks";
import type { Session, SessionState } from "../model/session.ts";

/** The session's state, redrawn on every change. */
export function useSession(session: Session): SessionState {
  const [state, setState] = useState(session.getState());
  useEffect(() => {
    setState(session.getState());
    return session.subscribe(() => setState(session.getState()));
  }, [session]);
  return state;
}

/** `performance.now()`, refreshed every `ms` while the component is shown. */
export function useNow(ms: number): number {
  const [now, setNow] = useState(() => performance.now());
  useEffect(() => {
    const handle = window.setInterval(() => setNow(performance.now()), ms);
    return () => window.clearInterval(handle);
  }, [ms]);
  return now;
}

/** True while the panel is narrow enough to stack the list above the detail. */
export function useNarrow(): boolean {
  const query = "(max-width: 640px)";
  const [narrow, setNarrow] = useState(() => window.matchMedia(query).matches);
  useEffect(() => {
    const list = window.matchMedia(query);
    const change = () => setNarrow(list.matches);
    list.addEventListener("change", change);
    return () => list.removeEventListener("change", change);
  }, []);
  return narrow;
}
