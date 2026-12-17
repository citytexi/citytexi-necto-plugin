import { t } from "../i18n/index.ts";
import type { Session, SessionState } from "../model/session.ts";
import type { ListedRule } from "../model/types.ts";
import { ConfirmButton } from "./ConfirmButton.tsx";
import { actionSummary, matchSummary } from "./format.ts";
import { ProblemText } from "./ProblemText.tsx";
import { RuleEditor } from "./RuleEditor.tsx";
import { RuleRow } from "./RuleRow.tsx";

interface Props {
  state: SessionState;
  session: Session;
  narrow: boolean;
  /** Runs `action` now, or after the user agrees to drop a changed draft. */
  guard: (action: () => void) => void;
}

export function RulesTab({ state, session, narrow, guard }: Props) {
  const { rules } = state;
  const connected = state.connection.kind === "connected";
  const list = rules.rules;
  const selected = list?.find((rule) => rule.id === rules.selectedId) ?? null;

  const toggle = async (rule: ListedRule, enabled: boolean) => {
    const result = await session.toggleRule(rule.id, enabled);
    if (result !== "exhausted") return;
    // Contract section 5: an exhausted rule needs a new count. Open the editor instead of sending 0.
    guard(() => {
      session.openRule(rule.id);
      const editor = session.getState().rules.editor;
      if (editor) session.updateDraft({ ...editor.draft, enabled: true });
    });
  };

  return (
    <div class="necto-dock-layout" data-detail-position={narrow ? "bottom" : undefined} style={{ flex: 1, minHeight: 0 }}>
      <div class="necto-body">
        {rules.loadError && (
          <div class="necto-notice necto-notice-danger">
            <ProblemText problem={rules.loadError} />
            <div>
              <button type="button" class="necto-button" onClick={() => void session.refreshRules()}>
                {t("Refresh")}
              </button>
            </div>
          </div>
        )}
        {list === null && !rules.loadError && (
          <div class="necto-empty">
            <div class="necto-empty-title">{t("Reading rules…")}</div>
          </div>
        )}
        {list !== null && list.length === 0 && (
          <div class="necto-empty">
            <div class="necto-empty-title">{t("No rules yet.")}</div>
            <button type="button" class="necto-button" onClick={() => guard(() => session.openNew())}>
              {t("New rule")}
            </button>
          </div>
        )}
        {list !== null && list.length > 0 && (
          <ul class="ni-list">
            {list.map((rule, index) => (
              <RuleRow
                key={rule.id}
                rule={rule}
                selected={rule.id === rules.selectedId}
                pending={rules.pendingIds.includes(rule.id)}
                connected={connected}
                first={index === 0}
                last={index === list.length - 1}
                onSelect={() => {
                  if (rule.id !== rules.selectedId || !rules.editor) guard(() => session.openRule(rule.id));
                }}
                onToggle={(enabled) => void toggle(rule, enabled)}
                onMove={(direction) => void session.moveRule(rule.id, direction)}
              />
            ))}
          </ul>
        )}
      </div>
      <div class="necto-detail">
        {rules.editor ? (
          <RuleEditor editor={rules.editor} session={session} connected={connected} />
        ) : selected ? (
          <RuleDetail rule={selected} session={session} connected={connected} pending={rules.pendingIds.includes(selected.id)} />
        ) : (
          <div class="necto-empty">
            <div class="necto-empty-title">{t("Select a rule or create a new one.")}</div>
          </div>
        )}
      </div>
    </div>
  );
}

interface DetailProps {
  rule: ListedRule;
  session: Session;
  connected: boolean;
  pending: boolean;
}

/** A selected rule without an open editor: read-only for unknown rules, with an Edit button for known ones. */
function RuleDetail({ rule, session, connected, pending }: DetailProps) {
  const match = matchSummary(rule);
  return (
    <div class="ni-form">
      <div class="necto-section-title">{rule.name ?? match.value}</div>
      {rule.known === null ? (
        <div class="necto-notice">
          <div class="necto-notice-title">{t("This rule uses a newer format than this panel. Update the panel to edit it.")}</div>
        </div>
      ) : (
        <div class="ni-row-meta">{actionSummary(rule)}</div>
      )}
      <pre class="necto-code-block">{JSON.stringify(rule.raw, null, 2)}</pre>
      <div class="ni-inline">
        {rule.known !== null && (
          <button type="button" class="necto-button" onClick={() => session.openRule(rule.id)}>
            {t("Edit")}
          </button>
        )}
        <ConfirmButton label={t("Delete")} danger disabled={!connected || pending} onConfirm={() => void session.removeRule(rule.id)} />
      </div>
    </div>
  );
}
