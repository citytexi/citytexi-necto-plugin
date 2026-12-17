// A button that asks once: the first click arms it, a second click within 3 seconds runs the action.
// `window.confirm` is not used because WKWebView does not guarantee it.
import { useEffect, useState } from "preact/hooks";
import { t } from "../i18n/index.ts";

interface Props {
  label: string;
  onConfirm: () => void;
  danger?: boolean;
  disabled?: boolean;
}

export function ConfirmButton({ label, onConfirm, danger, disabled }: Props) {
  const [armed, setArmed] = useState(false);
  useEffect(() => {
    if (!armed) return;
    const handle = window.setTimeout(() => setArmed(false), 3000);
    return () => window.clearTimeout(handle);
  }, [armed]);
  return (
    <button
      type="button"
      class={danger || armed ? "necto-button necto-button-danger" : "necto-button"}
      disabled={disabled}
      onClick={() => {
        if (!armed) return setArmed(true);
        setArmed(false);
        onConfirm();
      }}
    >
      {armed ? t("Click again to confirm") : label}
    </button>
  );
}
