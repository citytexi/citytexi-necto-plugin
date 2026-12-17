import { t } from "../i18n/index.ts";
import type { HeaderDraft } from "../model/rule-draft.ts";
import type { FieldError as FieldErrorValue } from "../model/validate.ts";
import { FieldError } from "./FieldError.tsx";

interface Props {
  headers: HeaderDraft[];
  onChange: (headers: HeaderDraft[]) => void;
  errors: FieldErrorValue[];
  /** Error path prefix, e.g. `mock.headers`. */
  path: string;
  disabled?: boolean;
}

export function HeadersField({ headers, onChange, errors, path, disabled }: Props) {
  const change = (index: number, patch: Partial<HeaderDraft>) =>
    onChange(headers.map((header, at) => (at === index ? { ...header, ...patch } : header)));
  return (
    <div class="ni-stack">
      {headers.map((header, index) => (
        <div key={index} class="ni-stack">
          <div class="ni-inline">
            <input
              class="necto-field ni-mono"
              aria-label={t("Header name")}
              placeholder={t("Name")}
              value={header.name}
              disabled={disabled}
              onInput={(event) => change(index, { name: event.currentTarget.value })}
            />
            <input
              class="necto-field ni-mono"
              aria-label={t("Header value")}
              placeholder={t("Value")}
              value={header.value}
              disabled={disabled}
              onInput={(event) => change(index, { value: event.currentTarget.value })}
            />
            <button
              type="button"
              class="necto-button necto-button-quiet"
              disabled={disabled}
              onClick={() => onChange(headers.filter((_, at) => at !== index))}
            >
              {t("Remove")}
            </button>
          </div>
          <FieldError errors={errors} path={`${path}.${index}.name`} />
          <FieldError errors={errors} path={`${path}.${index}.value`} />
        </div>
      ))}
      <div>
        <button
          type="button"
          class="necto-button necto-button-quiet"
          disabled={disabled}
          onClick={() => onChange([...headers, { name: "", value: "" }])}
        >
          {t("Add header")}
        </button>
      </div>
    </div>
  );
}
