import { t } from "../i18n/index.ts";
import type { Session } from "../model/session.ts";
import type { Conflict } from "../model/rules-state.ts";

/** Tells the user the saved rule moved on while they edited, and asks what to do. Nothing is overwritten first. */
export function ConflictBanner({ conflict, session }: { conflict: Conflict; session: Session }) {
  const button = (label: string, run: () => void, danger = false) => (
    <button type="button" class={danger ? "necto-button necto-button-danger" : "necto-button"} onClick={run}>
      {label}
    </button>
  );
  switch (conflict.kind) {
    case "changed":
      return (
        <div class="necto-notice" role="alert">
          <div class="necto-notice-title">{t("This rule changed in the app.")}</div>
          <p>{t("Reload the app's version and drop your edits, or keep your edits. Saving then overwrites the app's version.")}</p>
          <div class="ni-inline">
            {button(t("Reload from app"), () => session.resolveConflict("reload"))}
            {button(t("Keep my edits"), () => session.resolveConflict("keep"))}
          </div>
        </div>
      );
    case "becameUnknown":
      return (
        <div class="necto-notice necto-notice-danger" role="alert">
          <div class="necto-notice-title">{t("This rule changed in the app to a format this panel does not know.")}</div>
          <p>{t("It cannot be saved under the same id. Drop your edits, or save them as a new rule and leave the original as it is.")}</p>
          <div class="ni-inline">
            {button(t("Drop edits"), () => session.resolveConflict("discard"), true)}
            {button(t("Save as new rule"), () => session.resolveConflict("saveAsNew"))}
          </div>
        </div>
      );
    case "removed":
      return (
        <div class="necto-notice necto-notice-danger" role="alert">
          <div class="necto-notice-title">{t("This rule was deleted in the app.")}</div>
          <p>{t("Drop your edits, or add it again. Saving adds it at the end with the same id.")}</p>
          <div class="ni-inline">
            {button(t("Drop edits"), () => session.resolveConflict("discard"), true)}
            {button(t("Add it again"), () => session.resolveConflict("readd"))}
          </div>
        </div>
      );
  }
}
