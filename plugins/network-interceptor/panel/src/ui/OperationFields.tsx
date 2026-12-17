import { t } from "../i18n/index.ts";
import type { OperationDraft, RuleDraft } from "../model/rule-draft.ts";
import type { Target } from "../model/types.ts";
import type { FieldError as FieldErrorValue } from "../model/validate.ts";
import { BodyField } from "./BodyField.tsx";
import { FieldError } from "./FieldError.tsx";

type Op = OperationDraft["op"];

const blank = (op: Op): OperationDraft => {
  switch (op) {
    case "setStatus":
      return { op, value: "200" };
    case "setHeader":
      return { op, name: "", value: "" };
    case "removeHeader":
      return { op, name: "" };
    case "replaceBody":
      return { op, body: { encoding: "utf8", data: "" } };
    case "patchJson":
      return { op, patchText: '[{ "op": "replace", "path": "/", "value": null }]' };
  }
};

interface Props {
  modify: RuleDraft["modify"];
  onChange: (modify: RuleDraft["modify"]) => void;
  errors: FieldErrorValue[];
}

export function OperationFields({ modify, onChange, errors }: Props) {
  const ops: Array<[Op, string]> = [
    ["setStatus", t("Set status")],
    ["setHeader", t("Set header")],
    ["removeHeader", t("Remove header")],
    ["replaceBody", t("Replace body")],
    ["patchJson", t("Patch JSON")],
  ];
  const operations = modify.operations;
  const set = (next: OperationDraft[]) => onChange({ ...modify, operations: next });
  const change = (index: number, next: OperationDraft) => set(operations.map((item, at) => (at === index ? next : item)));
  const move = (index: number, by: -1 | 1) => {
    const next = [...operations];
    [next[index], next[index + by]] = [next[index + by], next[index]];
    set(next);
  };
  const targets: Array<[Target, string]> = [
    ["request", t("Request")],
    ["response", t("Response")],
  ];
  return (
    <>
      <div class="ni-field">
        <span class="ni-label">{t("Target")}</span>
        <div class="necto-segmented" role="group" aria-label={t("Target")}>
          {targets.map(([value, label]) => (
            <button key={value} type="button" aria-pressed={modify.target === value} onClick={() => onChange({ ...modify, target: value })}>
              {label}
            </button>
          ))}
        </div>
      </div>
      <div class="ni-field">
        <span class="ni-label">{t("Operations")}</span>
        <FieldError errors={errors} path="modify.operations" />
        {operations.map((operation, index) => {
          const path = `modify.operations.${index}`;
          return (
            <div key={index} class="ni-box ni-stack">
              <div class="ni-inline">
                <select
                  class="necto-field"
                  aria-label={t("Operation")}
                  value={operation.op}
                  onChange={(event) => change(index, blank(event.currentTarget.value as Op))}
                >
                  {ops.map(([value, label]) => (
                    <option key={value} value={value} disabled={value === "setStatus" && modify.target === "request"}>
                      {label}
                    </option>
                  ))}
                </select>
                <button type="button" class="necto-button necto-button-quiet" disabled={index === 0} onClick={() => move(index, -1)} aria-label={t("Move up")}>
                  ↑
                </button>
                <button
                  type="button"
                  class="necto-button necto-button-quiet"
                  disabled={index === operations.length - 1}
                  onClick={() => move(index, 1)}
                  aria-label={t("Move down")}
                >
                  ↓
                </button>
                <button type="button" class="necto-button necto-button-quiet" onClick={() => set(operations.filter((_, at) => at !== index))}>
                  {t("Remove")}
                </button>
              </div>
              <FieldError errors={errors} path={path} />
              <OperationBody operation={operation} onChange={(next) => change(index, next)} errors={errors} path={path} />
            </div>
          );
        })}
        <div>
          <button
            type="button"
            class="necto-button necto-button-quiet"
            onClick={() => set([...operations, blank(modify.target === "response" ? "setStatus" : "setHeader")])}
          >
            {t("Add operation")}
          </button>
        </div>
      </div>
    </>
  );
}

interface BodyProps {
  operation: OperationDraft;
  onChange: (operation: OperationDraft) => void;
  errors: FieldErrorValue[];
  path: string;
}

function OperationBody({ operation, onChange, errors, path }: BodyProps) {
  switch (operation.op) {
    case "setStatus":
      return (
        <>
          <input
            class="necto-field ni-mono"
            aria-label={t("Status")}
            inputMode="numeric"
            value={operation.value}
            onInput={(event) => onChange({ ...operation, value: event.currentTarget.value })}
          />
          <FieldError errors={errors} path={`${path}.value`} />
        </>
      );
    case "setHeader":
      return (
        <>
          <div class="ni-inline">
            <input
              class="necto-field ni-mono"
              aria-label={t("Header name")}
              placeholder={t("Name")}
              value={operation.name}
              onInput={(event) => onChange({ ...operation, name: event.currentTarget.value })}
            />
            <input
              class="necto-field ni-mono"
              aria-label={t("Header value")}
              placeholder={t("Value")}
              value={operation.value}
              onInput={(event) => onChange({ ...operation, value: event.currentTarget.value })}
            />
          </div>
          <FieldError errors={errors} path={`${path}.name`} />
          <FieldError errors={errors} path={`${path}.value`} />
        </>
      );
    case "removeHeader":
      return (
        <>
          <input
            class="necto-field ni-mono"
            aria-label={t("Header name")}
            placeholder={t("Name")}
            value={operation.name}
            onInput={(event) => onChange({ ...operation, name: event.currentTarget.value })}
          />
          <FieldError errors={errors} path={`${path}.name`} />
        </>
      );
    case "replaceBody":
      return (
        <BodyField
          body={operation.body}
          onChange={(body) => body && onChange({ ...operation, body })}
          errors={errors}
          path={`${path}.body`}
          allowNone={false}
        />
      );
    case "patchJson":
      return (
        <>
          <textarea
            class="necto-field ni-textarea"
            aria-label={t("JSON Patch (RFC 6902)")}
            value={operation.patchText}
            onInput={(event) => onChange({ ...operation, patchText: event.currentTarget.value })}
          />
          <span class="ni-hint">{t("A JSON array of RFC 6902 operations.")}</span>
          <FieldError errors={errors} path={`${path}.patchText`} />
          {errors
            .filter((error) => error.path.startsWith(`${path}.patch`) && error.path !== `${path}.patchText`)
            .slice(0, 1)
            .map((error) => (
              <FieldError key={error.path} errors={[error]} path={error.path} />
            ))}
        </>
      );
  }
}
