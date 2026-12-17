import "@necto/bridge/theme.css";
import "@necto/bridge/components.css";
import { render } from "preact";

const root = document.getElementById("root");
if (root) render(<p>Network Interceptor</p>, root);
