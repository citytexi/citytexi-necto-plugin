// Dev-only control bar for the mock host. Rendered in its own element, outside the panel.
import { render } from "preact";

export interface MockControls {
  requestBreakpoint(): void;
  responseBreakpoint(): void;
  truncatedBody(): void;
  streamingBody(): void;
  unknownTarget(): void;
  unknownEvent(): void;
  shortTimeout(): void;
  disconnect(): void;
  reconnect(): void;
  rejectNextCall(): void;
}

const BUTTONS: Array<[string, keyof MockControls]> = [
  ["Request breakpoint", "requestBreakpoint"],
  ["Response breakpoint", "responseBreakpoint"],
  ["Truncated body", "truncatedBody"],
  ["Streaming body", "streamingBody"],
  ["Unknown target", "unknownTarget"],
  ["Unknown event", "unknownEvent"],
  ["Short timeout", "shortTimeout"],
  ["Disconnect", "disconnect"],
  ["Reconnect", "reconnect"],
  ["Reject next call", "rejectNextCall"],
];

function Controls({ controls }: { controls: MockControls }) {
  return (
    <div class="necto-toolbar" style={{ flexWrap: "wrap", gap: "4px", borderTop: "1px dashed currentColor" }}>
      <span class="necto-caption">Mock host</span>
      {BUTTONS.map(([label, key]) => (
        <button key={key} type="button" class="necto-button necto-button-quiet" onClick={() => controls[key]()}>
          {label}
        </button>
      ))}
    </div>
  );
}

export function mountControls(controls: MockControls): void {
  const host = document.createElement("div");
  host.id = "mock-host-controls";
  document.body.append(host);
  render(<Controls controls={controls} />, host);
}
