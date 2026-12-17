import { errorText } from "../i18n/index.ts";
import type { FieldError as FieldErrorValue } from "../model/validate.ts";

/** Errors whose path is `path`, shown under the field. */
export function FieldError({ errors, path }: { errors: FieldErrorValue[]; path: string }) {
  const found = errors.filter((error) => error.path === path);
  if (found.length === 0) return null;
  return (
    <>
      {found.map((error) => (
        <span key={error.code} class="ni-error" role="alert">
          {errorText(error.code)}
        </span>
      ))}
    </>
  );
}
