import "@necto/bridge/theme.css";
import "@necto/bridge/components.css";
import { render } from "preact";

async function boot(): Promise<void> {
  // The mock host exists only in `yarn dev`; the production build drops this branch and the module.
  if (import.meta.env.DEV) {
    const { installMockHost } = await import("./dev/mock-host.ts");
    installMockHost();
  }
  const root = document.getElementById("root");
  if (root) render(<p>Network Interceptor</p>, root);
}

void boot();
