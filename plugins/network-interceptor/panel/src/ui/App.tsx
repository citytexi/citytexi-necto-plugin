import { useState } from "preact/hooks";
import { t } from "../i18n/index.ts";
import { activeRuleCount } from "../model/rules-state.ts";
import type { Session } from "../model/session.ts";
import { BreakpointsTab } from "./BreakpointsTab.tsx";
import { Header } from "./Header.tsx";
import { ProblemText } from "./ProblemText.tsx";
import { RulesTab } from "./RulesTab.tsx";
import { useNarrow, useSession } from "./use-session.ts";

type Tab = "rules" | "breakpoints";

export function App({ session }: { session: Session }) {
  const state = useSession(session);
  const narrow = useNarrow();
  const [tab, setTab] = useState<Tab>("rules");
  /** An action waiting for the user to agree to drop the changed draft. */
  const [pending, setPending] = useState<(() => void) | null>(null);

  if (state.connection.kind === "unavailable") {
    return (
      <div class="necto-app">
        <div class="necto-empty">
          <div class="necto-empty-title">{t("This panel works only inside Necto.")}</div>
        </div>
      </div>
    );
  }

  const guard = (action: () => void) => {
    if (state.rules.editor?.dirty) setPending(() => action);
    else action();
  };
  const ruleCount = state.rules.rules?.length ?? 0;
  const waiting = state.intercepts.entries.filter((entry) => entry.status === "waiting" || entry.status === "sending").length;

  return (
    <div class="necto-app">
      <Header connection={state.connection} activeCount={activeRuleCount(state.rules)} session={session} />
      <div class="necto-tabs" role="tablist">
        <button type="button" role="tab" class="necto-tab" aria-selected={tab === "rules"} onClick={() => setTab("rules")}>
          {t("Rules ({count})", { count: ruleCount })}
        </button>
        <button type="button" role="tab" class="necto-tab" aria-selected={tab === "breakpoints"} onClick={() => setTab("breakpoints")}>
          {t("Breakpoints ({count})", { count: waiting })}
        </button>
        <span class="ni-spacer" />
        <button
          type="button"
          class="necto-button"
          onClick={() =>
            guard(() => {
              setTab("rules");
              session.openNew();
            })
          }
        >
          {t("New rule")}
        </button>
      </div>
      {pending && (
        <div class="necto-notice" role="alert">
          <div class="necto-notice-title">{t("Discard your changes to this rule?")}</div>
          <div class="ni-inline">
            <button
              type="button"
              class="necto-button necto-button-danger"
              onClick={() => {
                const action = pending;
                setPending(null);
                session.closeEditor();
                action();
              }}
            >
              {t("Discard")}
            </button>
            <button type="button" class="necto-button" onClick={() => setPending(null)}>
              {t("Keep editing")}
            </button>
          </div>
        </div>
      )}
      {state.notice && (
        <div class="necto-notice necto-notice-danger" role="alert">
          <ProblemText problem={state.notice} />
          <div>
            <button type="button" class="necto-button necto-button-quiet" onClick={() => session.dismissNotice()}>
              {t("Dismiss")}
            </button>
          </div>
        </div>
      )}
      {tab === "rules" ? (
        <RulesTab state={state} session={session} narrow={narrow} guard={guard} />
      ) : (
        <BreakpointsTab state={state} session={session} narrow={narrow} />
      )}
    </div>
  );
}
