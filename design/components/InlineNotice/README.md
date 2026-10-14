Inline notices explain a state in place, next to the control it affects.

## Tones
- `sp-notice--warning`: recoverable or explanatory. Depth disabled by back-face placement; islands smaller than the nozzle.
- `sp-notice--danger` (`role="alert"`): an action failed. Import or export error, non-manifold mesh.
- `sp-notice--success`: export finished, with file name, body count and size.

## Rules
- Always icon + bold lead word(s) in the tone color + plain sentence in `ink`. The tone color is never the only signal.
- Say what happened, then what to do.
- Place directly above the control group it concerns. No toasts or modal alerts for these.

## Consumer provides
tone, lead, message.
