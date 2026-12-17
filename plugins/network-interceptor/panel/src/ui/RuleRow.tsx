import { t } from "../i18n/index.ts";
import type { ListedRule } from "../model/types.ts";
import { actionSummary, formatTime, matchSummary } from "./format.ts";

interface Props {
  rule: ListedRule;
  selected: boolean;
  pending: boolean;
  connected: boolean;
  first: boolean;
  last: boolean;
  onSelect: () => void;
  onToggle: (enabled: boolean) => void;
  onMove: (direction: -1 | 1) => void;
}

export function RuleRow({ rule, selected, pending, connected, first, last, onSelect, onToggle, onMove }: Props) {
  const known = rule.known !== null;
  const match = matchSummary(rule);
  const writable = known && connected && !pending;
  // An exhausted rule cannot be resent as listed (remaining 0 is not a valid input), so it cannot move.
  const exhausted = rule.remaining === 0;
  const moveTitle = exhausted ? t("Set a new count in the editor to move this rule.") : undefined;
  return (
    <li class="ni-row" aria-selected={selected} onClick={onSelect}>
      <div class="ni-move" onClick={(event) => event.stopPropagation()}>
        <button type="button" class="necto-button necto-button-quiet" disabled={!writable || exhausted || first} title={moveTitle} onClick={() => onMove(-1)} aria-label={t("Move up")}>
          ↑
        </button>
        <button type="button" class="necto-button necto-button-quiet" disabled={!writable || exhausted || last} title={moveTitle} onClick={() => onMove(1)} aria-label={t("Move down")}>
          ↓
        </button>
      </div>
      <button
        type="button"
        role="switch"
        class="necto-switch"
        aria-checked={rule.enabled}
        aria-label={t("Enabled")}
        disabled={!writable}
        onClick={(event) => {
          event.stopPropagation();
          onToggle(!rule.enabled);
        }}
      />
      <div class="ni-row-main">
        <div class="ni-row-title">
          {!known && <span class="necto-badge">{t("Read-only")}</span>} {rule.name ?? match.value}
        </div>
        <div class="ni-row-meta ni-mono">
          {match.method ?? t("Any")} · {match.type} · {match.value}
        </div>
        <div class="ni-row-meta">
          {actionSummary(rule)} · {t("hits {count}", { count: rule.hitCount })}
          {rule.lastHitAtMilliseconds !== undefined && ` · ${t("last hit {time}", { time: formatTime(rule.lastHitAtMilliseconds) })}`}
          {" · "}
          {rule.remaining === undefined ? t("no limit") : t("{count} left", { count: rule.remaining })}
          {pending && ` · ${t("Sending…")}`}
        </div>
        {rule.lastError && (
          <div class="ni-row-meta ni-error">
            {rule.lastError.reason}: {rule.lastError.message} ({formatTime(rule.lastError.atMilliseconds)})
          </div>
        )}
        {!known && <div class="ni-row-meta">{t("This rule uses a newer format than this panel. Update the panel to edit it.")}</div>}
      </div>
    </li>
  );
}
