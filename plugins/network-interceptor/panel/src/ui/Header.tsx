import { t } from "../i18n/index.ts";
import type { ConnectionStatus } from "../model/connection.ts";
import type { Session } from "../model/session.ts";
import { useNow } from "./use-session.ts";

interface Props {
  connection: ConnectionStatus;
  activeCount: number;
  session: Session;
}

export function Header({ connection, activeCount, session }: Props) {
  return (
    <div class="necto-toolbar" style={{ flexWrap: "wrap" }}>
      <ConnectionText connection={connection} session={session} />
      <span class="ni-spacer" />
      <button
        type="button"
        class="necto-button necto-button-quiet"
        disabled={connection.kind !== "connected"}
        onClick={() => void session.refreshRules()}
      >
        {t("Refresh")}
      </button>
      <div class="ni-hint" style={{ flexBasis: "100%" }}>
        {t("{count} rules active. Rules keep applying while the app is connected, even if you disable this panel. Turn rules off or delete them to stop.", { count: activeCount })}
      </div>
    </div>
  );
}

function ConnectionText({ connection, session }: { connection: ConnectionStatus; session: Session }) {
  const now = useNow(1000);
  switch (connection.kind) {
    case "unavailable":
      return <span class="necto-status necto-status-idle">{t("Outside Necto")}</span>;
    case "connecting":
      return <span class="necto-status necto-status-info">{t("Connecting…")}</span>;
    case "connected":
      return <span class="necto-status necto-status-ok">{t("Connected")}</span>;
    case "retrying": {
      const seconds = Math.max(0, Math.ceil((connection.retryAt - now) / 1000));
      const label =
        connection.reason === "noTarget"
          ? t("No app selected.")
          : connection.reason === "operationsUnavailable"
            ? t("The app cannot run this panel's operations.")
            : t("Disconnected.");
      return (
        <span class="ni-inline">
          <span class="necto-status necto-status-warning">{label}</span>
          {connection.message && <span class="ni-hint">{connection.message}</span>}
          <span class="ni-hint">{t("Retrying in {seconds}s", { seconds })}</span>
          <button type="button" class="necto-button" onClick={() => session.retryNow()}>
            {t("Retry now")}
          </button>
        </span>
      );
    }
  }
}
