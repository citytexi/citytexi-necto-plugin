import { t } from "../i18n/index.ts";
import type { BodyDraft } from "../model/rule-draft.ts";
import type { FieldError as FieldErrorValue } from "../model/validate.ts";
import { FieldError } from "./FieldError.tsx";

interface Props {
  body: BodyDraft | null;
  onChange: (body: BodyDraft | null) => void;
  errors: FieldErrorValue[];
  /** Error path prefix, e.g. `mock.body`. */
  path: string;
  /** Whether "no body" is a choice (a mock response may have none; a replacement body may not). */
  allowNone: boolean;
  disabled?: boolean;
}

type Choice = "none" | BodyDraft["encoding"];

export function BodyField({ body, onChange, errors, path, allowNone, disabled }: Props) {
  const choice: Choice = body === null ? "none" : body.encoding;
  const choices: Array<[Choice, string]> = [
    ...(allowNone ? [["none", t("No body")] as [Choice, string]] : []),
    ["utf8", t("Text (UTF-8)")],
    ["base64", t("Base64")],
  ];
  const pick = (next: Choice) => onChange(next === "none" ? null : { encoding: next, data: body?.data ?? "" });
  return (
    <div class="ni-stack">
      <div class="necto-segmented" role="group" aria-label={t("Body")}>
        {choices.map(([value, label]) => (
          <button
            key={value}
            type="button"
            aria-pressed={choice === value}
            disabled={disabled}
            onClick={() => pick(value)}
          >
            {label}
          </button>
        ))}
      </div>
      {body !== null && (
        <textarea
          class="necto-field ni-textarea"
          aria-label={t("Body")}
          value={body.data}
          disabled={disabled}
          onInput={(event) => onChange({ ...body, data: event.currentTarget.value })}
        />
      )}
      <FieldError errors={errors} path={`${path}.data`} />
    </div>
  );
}
