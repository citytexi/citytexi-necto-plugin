import { t } from "../i18n/index.ts";
import type { InterceptEntry } from "../model/intercepts-state.ts";
import { deepEqual } from "../model/json.ts";
import { buildResume, canEditBody, draftFromIntercept, isKnownTarget, type InterceptDraft } from "../model/resume.ts";
import type { Session } from "../model/session.ts";
import type { Body, Header } from "../model/types.ts";
import { BodyField } from "./BodyField.tsx";
import { ConfirmButton } from "./ConfirmButton.tsx";
import { FieldError } from "./FieldError.tsx";
import { bodySize } from "./format.ts";
import { HeadersField } from "./HeadersField.tsx";
import { ProblemText } from "./ProblemText.tsx";

interface Props {
  entry: InterceptEntry;
  session: Session;
  connected: boolean;
}

export function InterceptDetail({ entry, session, connected }: Props) {
  const { intercept } = entry;
  const known = isKnownTarget(intercept);
  const original = draftFromIntercept(intercept);
  const draft = entry.draft ?? original;
  const changed = entry.draft !== null && !deepEqual(entry.draft, original);
  const errors = known ? buildResume(intercept, draft, "apply").errors : [];
  const sending = entry.status === "sending";
  const open = entry.status === "waiting" || entry.status === "unknown";
  const canAct = open && connected;
  const edit = (patch: Partial<InterceptDraft>) => session.setInterceptDraft(intercept.id, { ...draft, ...patch });
  const editRequest = known && intercept.target === "request";
  const editResponse = known && intercept.target === "response";

  return (
    <div class="ni-form">
      <div class="necto-section-title">
        {intercept.target} · {intercept.request.method} {intercept.request.url}
      </div>
      {!known && <div class="necto-notice">{t("This breakpoint pauses at a point this panel does not know. You can only continue or abort it.")}</div>}

      <section class="ni-stack">
        <div class="necto-section-title">{t("Request")}</div>
        {editRequest ? (
          <>
            <div class="ni-field">
              <label for="intercept-method">{t("Method")}</label>
              <input id="intercept-method" class="necto-field ni-mono" value={draft.method} disabled={!open} onInput={(event) => edit({ method: event.currentTarget.value })} />
              <FieldError errors={errors} path="method" />
            </div>
            <div class="ni-field">
              <label for="intercept-url">{t("URL")}</label>
              <input id="intercept-url" class="necto-field ni-mono" value={draft.url} disabled={!open} onInput={(event) => edit({ url: event.currentTarget.value })} />
              <FieldError errors={errors} path="url" />
            </div>
            <EditableParts entry={entry} draft={draft} errors={errors} edit={edit} disabled={!open} />
          </>
        ) : (
          <ReadOnlyParts
            pairs={[
              [t("Method"), intercept.request.method],
              [t("URL"), intercept.request.url],
            ]}
            headers={intercept.request.headers}
            body={intercept.request.body}
            bodyUnavailable={intercept.request.bodyUnavailable}
          />
        )}
      </section>

      {intercept.response && (
        <section class="ni-stack">
          <div class="necto-section-title">{t("Response")}</div>
          {editResponse ? (
            <>
              <div class="ni-field">
                <label for="intercept-status">{t("Status")}</label>
                <input id="intercept-status" class="necto-field ni-mono" inputMode="numeric" value={draft.status} disabled={!open} onInput={(event) => edit({ status: event.currentTarget.value })} />
                <FieldError errors={errors} path="status" />
              </div>
              <EditableParts entry={entry} draft={draft} errors={errors} edit={edit} disabled={!open} />
            </>
          ) : (
            <ReadOnlyParts
              pairs={[[t("Status"), String(intercept.response.status)]]}
              headers={intercept.response.headers}
              body={intercept.response.body}
              bodyUnavailable={intercept.response.bodyUnavailable}
            />
          )}
        </section>
      )}

      {entry.error && <ProblemText problem={entry.error} />}
      {entry.status === "ended" && <div class="ni-hint">{t("Ended: {reason}", { reason: entry.endReason ?? "" })}</div>}
      {entry.status === "unknown" && <div class="ni-hint">{t("Connection lost: state unknown.")}</div>}

      {open && (
        <div class="ni-inline">
          {known && (
            <button
              type="button"
              class="necto-button necto-button-primary"
              disabled={!canAct || sending || errors.length > 0}
              onClick={() => void session.resume(intercept.id, "apply")}
            >
              {t("Continue with changes")}
            </button>
          )}
          {changed ? (
            <ConfirmButton label={t("Continue unchanged")} disabled={!canAct || sending} onConfirm={() => void session.resume(intercept.id, "proceed")} />
          ) : (
            <button type="button" class="necto-button" disabled={!canAct || sending} onClick={() => void session.resume(intercept.id, "proceed")}>
              {t("Continue unchanged")}
            </button>
          )}
          <span class="ni-spacer" />
          <button type="button" class="necto-button necto-button-danger" disabled={!canAct || sending} onClick={() => void session.resume(intercept.id, "abort")}>
            {t("Abort")}
          </button>
        </div>
      )}
      {sending && <div class="ni-hint">{t("Sending…")}</div>}
    </div>
  );
}

interface EditableProps {
  entry: InterceptEntry;
  draft: InterceptDraft;
  errors: ReturnType<typeof buildResume>["errors"];
  edit: (patch: Partial<InterceptDraft>) => void;
  disabled: boolean;
}

/** Headers and body of the paused side. The body is editable only when the panel holds all of it. */
function EditableParts({ entry, draft, errors, edit, disabled }: EditableProps) {
  const side = entry.intercept.target === "response" ? entry.intercept.response : entry.intercept.request;
  return (
    <>
      <div class="ni-field">
        <span class="ni-label">{t("Headers")}</span>
        <HeadersField headers={draft.headers} onChange={(headers) => edit({ headers })} errors={errors} path="headers" disabled={disabled} />
      </div>
      <div class="ni-field">
        <span class="ni-label">{t("Body")}</span>
        {canEditBody(entry.intercept) && draft.body ? (
          <BodyField body={draft.body} onChange={(body) => body && edit({ body })} errors={errors} path="body" allowNone={false} disabled={disabled} />
        ) : (
          <>
            <BodyView body={side?.body} bodyUnavailable={side?.bodyUnavailable} />
            <span class="ni-hint">{t("This body cannot be edited.")}</span>
          </>
        )}
      </div>
    </>
  );
}

interface ReadOnlyProps {
  pairs: Array<[string, string]>;
  headers: Header[];
  body?: Body;
  bodyUnavailable?: string;
}

function ReadOnlyParts({ pairs, headers, body, bodyUnavailable }: ReadOnlyProps) {
  return (
    <>
      <dl class="necto-pairs">
        {pairs.map(([label, value]) => (
          <div key={label}>
            <dt>{label}</dt>
            <dd>{value}</dd>
          </div>
        ))}
        {headers.map((header, index) => (
          <div key={`h${index}`}>
            <dt>{header.name}</dt>
            <dd>{header.value}</dd>
          </div>
        ))}
      </dl>
      <BodyView body={body} bodyUnavailable={bodyUnavailable} />
    </>
  );
}

/** A body as the app sent it: text, base64 text, or an unknown encoding shown with its name. */
function BodyView({ body, bodyUnavailable }: { body?: Body; bodyUnavailable?: string }) {
  if (bodyUnavailable !== undefined) return <div class="ni-hint">{t("Body not available: {reason}", { reason: bodyUnavailable })}</div>;
  if (!body) return <div class="ni-hint">{t("No body")}</div>;
  const size = bodySize(body);
  return (
    <div class="ni-stack">
      <div class="ni-hint">
        {body.encoding !== "utf8" && `${t("Encoding: {encoding}", { encoding: body.encoding })} `}
        {size}
      </div>
      <pre class="necto-code-block">{body.data}</pre>
    </div>
  );
}
