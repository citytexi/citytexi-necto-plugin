import { errorText, t } from "../i18n/index.ts";
import { ruleFromDraft, type RuleDraft } from "../model/rule-draft.ts";
import type { Editor } from "../model/rules-state.ts";
import type { Session } from "../model/session.ts";
import { fitsInputLimit } from "../model/size.ts";
import { ConfirmButton } from "./ConfirmButton.tsx";
import { ConflictBanner } from "./ConflictBanner.tsx";
import { FieldError } from "./FieldError.tsx";
import { MockFields } from "./MockFields.tsx";
import { OperationFields } from "./OperationFields.tsx";
import { ProblemText } from "./ProblemText.tsx";

interface Props {
  editor: Editor;
  session: Session;
  connected: boolean;
}

export function RuleEditor({ editor, session, connected }: Props) {
  const { draft } = editor;
  const { rule, errors } = ruleFromDraft(draft);
  const tooLarge = rule !== null && !fitsInputLimit({ rule });
  const update = (patch: Partial<RuleDraft>) => session.updateDraft({ ...draft, ...patch });
  const canSave = rule !== null && !tooLarge && !editor.saving && connected && editor.conflict === null;
  const actions: Array<[RuleDraft["actionType"], string]> = [
    ["mock", t("Mock")],
    ["modify", t("Modify")],
    ["breakpoint", t("Breakpoint")],
  ];
  return (
    <form
      class="ni-form"
      onSubmit={(event) => {
        event.preventDefault();
        if (canSave) void session.saveDraft();
      }}
    >
      <div class="necto-section-title">{editor.isNew ? t("New rule") : t("Edit rule")}</div>
      {editor.conflict && <ConflictBanner conflict={editor.conflict} session={session} />}

      <div class="ni-field">
        <label for="rule-name">{t("Name")}</label>
        <input
          id="rule-name"
          class="necto-field"
          placeholder={t("Optional")}
          value={draft.name ?? ""}
          onInput={(event) => {
            const value = event.currentTarget.value;
            update({ name: value === "" && editor.base?.name === undefined ? null : value });
          }}
        />
        <FieldError errors={errors} path="name" />
      </div>

      <label class="ni-inline">
        <button
          type="button"
          role="switch"
          class="necto-switch"
          aria-checked={draft.enabled}
          aria-label={t("Enabled")}
          onClick={() => update({ enabled: !draft.enabled })}
        />
        <span>{t("Enabled")}</span>
      </label>

      <div class="ni-field">
        <label for="rule-method">{t("Method")}</label>
        <input
          id="rule-method"
          class="necto-field ni-mono"
          placeholder={t("Any method")}
          value={draft.method}
          onInput={(event) => update({ method: event.currentTarget.value })}
        />
        <FieldError errors={errors} path="method" />
      </div>

      <div class="ni-field">
        <span class="ni-label">{t("URL")}</span>
        <div class="ni-inline">
          <div class="necto-segmented" role="group" aria-label={t("URL match")}>
            <button type="button" aria-pressed={draft.urlType === "glob"} onClick={() => update({ urlType: "glob" })}>
              {t("Glob")}
            </button>
            <button type="button" aria-pressed={draft.urlType === "exact"} onClick={() => update({ urlType: "exact" })}>
              {t("Exact")}
            </button>
          </div>
          <input
            class="necto-field ni-mono"
            aria-label={t("URL")}
            placeholder="https://api.example.com/users/*"
            value={draft.urlValue}
            onInput={(event) => update({ urlValue: event.currentTarget.value })}
          />
        </div>
        <span class="ni-hint">{t("Write the URL in normal form: lowercase host, no default port.")}</span>
        <FieldError errors={errors} path="urlValue" />
      </div>

      <div class="ni-field">
        <label for="rule-remaining">{t("Times to apply")}</label>
        <input
          id="rule-remaining"
          class="necto-field ni-mono"
          inputMode="numeric"
          placeholder={t("No limit")}
          value={draft.remaining}
          onInput={(event) => update({ remaining: event.currentTarget.value })}
        />
        <FieldError errors={errors} path="remaining" />
      </div>

      <div class="ni-field">
        <span class="ni-label">{t("Action")}</span>
        <div class="necto-segmented" role="group" aria-label={t("Action")}>
          {actions.map(([value, label]) => (
            <button key={value} type="button" aria-pressed={draft.actionType === value} onClick={() => update({ actionType: value })}>
              {label}
            </button>
          ))}
        </div>
      </div>

      {draft.actionType === "mock" && <MockFields mock={draft.mock} onChange={(mock) => update({ mock })} errors={errors} />}
      {draft.actionType === "modify" && (
        <OperationFields modify={draft.modify} onChange={(modify) => update({ modify })} errors={errors} />
      )}
      {draft.actionType === "breakpoint" && (
        <div class="ni-field">
          <span class="ni-label">{t("Pause on")}</span>
          <div class="necto-segmented" role="group" aria-label={t("Pause on")}>
            <button type="button" aria-pressed={draft.breakpointTarget === "request"} onClick={() => update({ breakpointTarget: "request" })}>
              {t("Request")}
            </button>
            <button type="button" aria-pressed={draft.breakpointTarget === "response"} onClick={() => update({ breakpointTarget: "response" })}>
              {t("Response")}
            </button>
          </div>
        </div>
      )}

      {tooLarge && <span class="ni-error">{errorText("inputTooLarge")}</span>}
      {editor.saveError && <ProblemText problem={editor.saveError} />}
      {!connected && <span class="ni-hint">{errorText("notConnected")}</span>}

      <div class="ni-inline">
        <button type="submit" class="necto-button necto-button-primary" disabled={!canSave}>
          {editor.saving ? t("Saving…") : t("Save")}
        </button>
        {editor.dirty ? (
          <ConfirmButton label={t("Discard changes")} onConfirm={() => session.closeEditor()} />
        ) : (
          <button type="button" class="necto-button" onClick={() => session.closeEditor()}>
            {t("Close")}
          </button>
        )}
        <span class="ni-spacer" />
        {!editor.isNew && (
          <ConfirmButton
            label={t("Delete")}
            danger
            disabled={!connected || editor.saving}
            onConfirm={() => void session.removeRule(draft.id)}
          />
        )}
      </div>
    </form>
  );
}
