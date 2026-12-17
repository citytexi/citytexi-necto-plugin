import { useState } from "preact/hooks";
import { t } from "../i18n/index.ts";
import { remainingMs, type InterceptEntry } from "../model/intercepts-state.ts";
import type { Session, SessionState } from "../model/session.ts";
import { InterceptDetail } from "./InterceptDetail.tsx";
import { useNow } from "./use-session.ts";

interface Props {
  state: SessionState;
  session: Session;
  narrow: boolean;
}

export function BreakpointsTab({ state, session, narrow }: Props) {
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const now = useNow(1000);
  const entries = state.intercepts.entries;
  const selected = entries.find((entry) => entry.intercept.id === selectedId) ?? null;
  const connected = state.connection.kind === "connected";
  const ruleName = (entry: InterceptEntry) =>
    state.rules.rules?.find((rule) => rule.id === entry.intercept.ruleId)?.name ?? entry.intercept.ruleId;
  const subscribed = connected || entries.length > 0;

  return (
    <div class="necto-dock-layout" data-detail-position={narrow ? "bottom" : undefined} style={{ flex: 1, minHeight: 0 }}>
      <div class="necto-body">
        {!subscribed && (
          <div class="necto-empty">
            <div class="necto-empty-title">{t("Connecting…")}</div>
          </div>
        )}
        {subscribed && entries.length === 0 && (
          <div class="necto-empty">
            <div class="necto-empty-title">{t("No paused requests.")}</div>
            <p>{t("Requests that match a breakpoint rule show up here.")}</p>
          </div>
        )}
        {entries.length > 0 && (
          <ul class="ni-list">
            {entries.map((entry) => {
              const id = entry.intercept.id;
              const done = entry.status === "ended" || entry.status === "unknown";
              return (
                <li key={id} class={done ? "ni-row ni-dim" : "ni-row"} aria-selected={id === selectedId} onClick={() => setSelectedId(id)}>
                  <div class="ni-row-main">
                    <div class="ni-row-title ni-mono">
                      {entry.intercept.target} · {entry.intercept.request.method} {entry.intercept.request.url}
                    </div>
                    <div class="ni-row-meta">
                      {ruleName(entry)} · <EntryStatus entry={entry} now={now} />
                    </div>
                  </div>
                  {done && (
                    <button
                      type="button"
                      class="necto-button necto-button-quiet"
                      onClick={(event) => {
                        event.stopPropagation();
                        session.dismissIntercept(id);
                      }}
                    >
                      {t("Dismiss")}
                    </button>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </div>
      <div class="necto-detail">
        {selected ? (
          <InterceptDetail entry={selected} session={session} connected={connected} />
        ) : (
          <div class="necto-empty">
            <div class="necto-empty-title">{t("Select a breakpoint.")}</div>
          </div>
        )}
      </div>
    </div>
  );
}

function EntryStatus({ entry, now }: { entry: InterceptEntry; now: number }) {
  switch (entry.status) {
    case "waiting":
      return <>{t("{seconds}s left", { seconds: Math.ceil(remainingMs(entry, now) / 1000) })}</>;
    case "sending":
      return <>{t("Sending…")}</>;
    case "unknown":
      return <>{t("Connection lost: state unknown.")}</>;
    case "ended":
      return <>{t("Ended: {reason}", { reason: entry.endReason ?? "" })}</>;
  }
}
