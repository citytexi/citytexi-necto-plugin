import { errorText } from "../i18n/index.ts";
import type { Problem } from "../model/validate.ts";

/** A host message as it came, or the panel's own explanation of a local check. */
export function ProblemText({ problem }: { problem: Problem }) {
  return (
    <span class="ni-error" role="alert">
      {problem.kind === "host" ? problem.message : errorText(problem.code)}
    </span>
  );
}
