import { t } from "../i18n/index.ts";
import type { RuleDraft } from "../model/rule-draft.ts";
import type { FieldError as FieldErrorValue } from "../model/validate.ts";
import { BodyField } from "./BodyField.tsx";
import { FieldError } from "./FieldError.tsx";
import { HeadersField } from "./HeadersField.tsx";

interface Props {
  mock: RuleDraft["mock"];
  onChange: (mock: RuleDraft["mock"]) => void;
  errors: FieldErrorValue[];
}

export function MockFields({ mock, onChange, errors }: Props) {
  return (
    <>
      <div class="ni-field">
        <label for="mock-status">{t("Status")}</label>
        <input
          id="mock-status"
          class="necto-field ni-mono"
          inputMode="numeric"
          value={mock.status}
          onInput={(event) => onChange({ ...mock, status: event.currentTarget.value })}
        />
        <FieldError errors={errors} path="mock.status" />
      </div>
      <div class="ni-field">
        <span class="ni-label">{t("Headers")}</span>
        {mock.headers === null ? (
          <div>
            <button type="button" class="necto-button necto-button-quiet" onClick={() => onChange({ ...mock, headers: [] })}>
              {t("Add headers")}
            </button>
          </div>
        ) : (
          <HeadersField
            headers={mock.headers}
            onChange={(headers) => onChange({ ...mock, headers })}
            errors={errors}
            path="mock.headers"
          />
        )}
      </div>
      <div class="ni-field">
        <span class="ni-label">{t("Body")}</span>
        <BodyField
          body={mock.body}
          onChange={(body) => onChange({ ...mock, body })}
          errors={errors}
          path="mock.body"
          allowNone
        />
      </div>
    </>
  );
}
