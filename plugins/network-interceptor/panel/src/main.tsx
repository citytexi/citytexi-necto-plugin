import "@necto/bridge/theme.css";
import "@necto/bridge/components.css";
import "./ui/styles.css";
import { render } from "preact";
import { createBridgePort } from "./bridge/client.ts";
import { createSession } from "./model/session.ts";
import { App } from "./ui/App.tsx";

async function boot(): Promise<void> {
  // The mock host exists only in `yarn dev`; the production build drops this branch and the module.
  if (import.meta.env.DEV) {
    const { installMockHost } = await import("./dev/mock-host.ts");
    installMockHost();
  }
  const session = createSession(createBridgePort(), {
    now: () => performance.now(),
    setTimeout: (fn, ms) => window.setTimeout(fn, ms),
    clearTimeout: (handle) => window.clearTimeout(handle as number),
  });
  const root = document.getElementById("root");
  if (root) render(<App session={session} />, root);
  session.start();
}

void boot();
